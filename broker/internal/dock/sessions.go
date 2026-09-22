package dock

import (
	"codexdock/internal/workspaces"
	"context"
	"encoding/json"
	"errors"
	"path"
	"sort"
	"strings"
)

// Only metadata required by the UI leaves the broker. No transcript or config secrets.
type ThreadSummary struct {
	Ephemeral       bool            `json:"ephemeral"`
	ID              string          `json:"id"`
	Name            string          `json:"name"`
	Cwd             string          `json:"cwd"`
	Model           string          `json:"model"`
	ModelProvider   string          `json:"modelProvider"`
	ReasoningEffort string          `json:"reasoningEffort"`
	Status          json.RawMessage `json:"status"`
	Source          json.RawMessage `json:"source"`
	ThreadSource    string          `json:"threadSource"`
	ParentThreadID  string          `json:"parentThreadId"`
	UpdatedAt       int64           `json:"updatedAt"`
}
type SessionPage struct {
	Workspaces      bool            `json:"workspaces"`
	ArchiveSessions bool            `json:"archiveSessions"`
	Data            []ThreadSummary `json:"data"`
	NextCursor      string          `json:"nextCursor,omitempty"`
	BrokerVersion   string          `json:"brokerVersion"`
	Settings        bool            `json:"settings"`
	Commands        bool            `json:"commands"`
	CreateSessions  bool            `json:"createSessions"`
	SavedSessions   bool            `json:"savedSessions"`
}

func readThread(ctx context.Context, b Backend, id string) (ThreadSummary, error) {
	raw, err := b.Call(ctx, "thread/read", map[string]any{"threadId": id, "includeTurns": false})
	if err != nil {
		return ThreadSummary{}, err
	}
	var result struct {
		Thread ThreadSummary `json:"thread"`
	}
	if err = json.Unmarshal(raw, &result); err != nil {
		return ThreadSummary{}, err
	}
	if result.Thread.ID != id {
		return ThreadSummary{}, errors.New("invalid thread response")
	}
	return result.Thread, nil
}
func ListSessions(ctx context.Context, b Backend, saved bool, cursor string) (SessionPage, error) {
	page := SessionPage{Data: []ThreadSummary{}, BrokerVersion: "0.1.15", Commands: true, Settings: true, SavedSessions: true, CreateSessions: true}
	if saved {
		raw, err := b.Call(ctx, "thread/list", map[string]any{"limit": 30, "cursor": nullableCursor(cursor), "sortKey": "updated_at", "sortDirection": "desc"})
		if err != nil {
			return page, err
		}
		if err = json.Unmarshal(raw, &page); err != nil {
			return page, err
		}
	} else {
		raw, err := b.Call(ctx, "thread/loaded/list", map[string]any{"limit": 30, "cursor": nullableCursor(cursor)})
		if err != nil {
			return page, err
		}
		var ids struct {
			Data       []string `json:"data"`
			NextCursor string   `json:"nextCursor"`
		}
		if err = json.Unmarshal(raw, &ids); err != nil {
			return page, err
		}
		page.NextCursor = ids.NextCursor
		for _, id := range ids.Data {
			thread, err := readThread(ctx, b, id)
			// Never silently turn a read failure into a successful empty list.
			if err != nil {
				return page, err
			}
			page.Data = append(page.Data, thread)
		}
		sort.SliceStable(page.Data, func(i, j int) bool { return page.Data[i].UpdatedAt > page.Data[j].UpdatedAt })
	}
	for i := range page.Data {
		if strings.TrimSpace(page.Data[i].Name) == "" {
			page.Data[i].Name = "Codex-Session · " + shortID(page.Data[i].ID)
		}
	}
	return page, nil
}
func nullableCursor(cursor string) any {
	if cursor == "" {
		return nil
	}
	return cursor
}
func shortID(id string) string {
	if len(id) > 8 {
		return id[len(id)-8:]
	}
	return id
}

// Start a persistent conversation without starting a model turn or changing its permissions.
func CreateSession(ctx context.Context, b Backend, cwd string, title ...string) (ThreadSummary, error) {
	if !path.IsAbs(cwd) || len(cwd) > 4096 || strings.ContainsAny(cwd, "\x00\r\n") {
		return ThreadSummary{}, errors.New("Bitte einen absoluten WSL-Arbeitsordner angeben")
	}
	name := path.Base(path.Clean(cwd))
	if name == "/" {
		name = "WSL"
	}
	if len(title) > 0 && strings.TrimSpace(title[0]) != "" {
		name = strings.TrimSpace(title[0])
	}
	if len(name) > 200 || strings.ContainsAny(name, "\x00\r\n") {
		return ThreadSummary{}, userError("Titel ist ungültig oder länger als 200 Bytes")
	}
	// Explicit supported history format: daemon paginated mode cannot reopen a
	// newly named empty thread reliably (missing source rollout).
	raw, err := b.Call(ctx, "thread/start", map[string]any{"cwd": path.Clean(cwd), "ephemeral": false, "historyMode": "legacy"})
	if err != nil {
		return ThreadSummary{}, err
	}
	var result struct {
		Thread ThreadSummary `json:"thread"`
	}
	if err = json.Unmarshal(raw, &result); err != nil {
		return ThreadSummary{}, err
	}
	if result.Thread.ID == "" {
		return ThreadSummary{}, errors.New("Session wurde nicht bestätigt; Übersicht prüfen, nicht automatisch wiederholen")
	}
	// Creation succeeded. Never hide that fact or invite a second creation if naming fails.
	result.Thread.Name = name
	if _, err = b.Call(ctx, "thread/name/set", map[string]any{"threadId": result.Thread.ID, "name": name}); err != nil {
		return result.Thread, userError("Session erstellt, Titel konnte nicht gespeichert werden. Bitte in der Übersicht öffnen; nicht erneut erstellen.")
	}
	return result.Thread, nil
}

// Validate identity before subscribing. Failed resumes must never be reported as success.
func ResumeSession(ctx context.Context, b Backend, id string) (json.RawMessage, error) {
	if _, err := readThread(ctx, b, id); err != nil {
		return nil, err
	}
	return b.Call(ctx, "thread/resume", map[string]any{"threadId": id, "excludeTurns": true})
}
func ReadHistory(ctx context.Context, b Backend, id, cursor string) (json.RawMessage, error) {
	p := map[string]any{"threadId": id, "limit": 10, "itemsView": "summary", "sortDirection": "desc"}
	if cursor != "" {
		p["cursor"] = cursor
	}
	return b.Call(ctx, "thread/turns/list", p)
}

// Filesystem checks happen in the same WSL distribution/user as the Codex daemon.
func CreateManagedSession(ctx context.Context, b Backend, manager workspaces.Manager, cmd Command) (ThreadSummary, error) {
	if manager == nil {
		return ThreadSummary{}, userError("Arbeitsordnerprüfung nicht verfügbar; Broker aktualisieren")
	}
	if len(cmd.Title) > 200 || strings.ContainsAny(cmd.Title, "\x00\r\n") {
		return ThreadSummary{}, userError("Ungültiger Titel")
	}
	raw, err := manager(ctx, workspaces.Request{Action: "prepare", Mode: cmd.WorkspaceMode, Cwd: cmd.Cwd, Name: cmd.FolderName, Repository: cmd.Repository, BaseBranch: cmd.BaseBranch, Branch: cmd.Branch})
	if err != nil {
		return ThreadSummary{}, userError(err.Error())
	}
	var ready struct {
		Cwd string `json:"cwd"`
	}
	if json.Unmarshal(raw, &ready) != nil || ready.Cwd == "" {
		return ThreadSummary{}, errors.New("invalid workspace response")
	}
	thread, err := CreateSession(ctx, b, ready.Cwd, cmd.Title)
	if err != nil && cmd.WorkspaceMode != "" && cmd.WorkspaceMode != "existing" {
		return thread, userError("Ordner angelegt, Sessionstart nicht vollständig bestätigt. Übersicht prüfen und den vorhandenen Ordner auswählen; nicht erneut anlegen.")
	}
	return thread, err
}
func ArchiveSession(ctx context.Context, b Backend, id string) (json.RawMessage, error) {
	t, err := readThread(ctx, b, id)
	if err != nil {
		return nil, err
	}
	var state struct {
		Type string `json:"type"`
	}
	json.Unmarshal(t.Status, &state)
	if state.Type != "idle" && state.Type != "notLoaded" {
		return nil, userError("Session arbeitet oder Status ist unklar. Erst beenden und dann archivieren.")
	}
	return b.Call(ctx, "thread/archive", map[string]any{"threadId": id})
}
