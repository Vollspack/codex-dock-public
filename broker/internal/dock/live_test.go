package dock

import (
	"codexdock/internal/codex"
	"codexdock/internal/workspaces"
	"context"
	"encoding/json"
	"os"
	"testing"
	"time"
)

// Opt in explicitly: exercises metadata APIs against the installed daemon, never sends a turn.
func TestLiveSessionMetadataAndCommands(t *testing.T) {
	executable := os.Getenv("CODEX_DOCK_LIVE_CODEX")
	savedID := os.Getenv("CODEX_DOCK_LIVE_SAVED_THREAD")
	if executable == "" || savedID == "" {
		t.Skip("set CODEX_DOCK_LIVE_CODEX and CODEX_DOCK_LIVE_SAVED_THREAD to run against a real daemon")
	}
	ctx, cancel := context.WithTimeout(context.Background(), 90*time.Second)
	defer cancel()
	b, err := codex.Connect(ctx, []string{executable, "app-server", "proxy"})
	if err != nil {
		t.Fatal(err)
	}
	defer b.Close()
	raw, err := b.Call(ctx, "thread/start", map[string]any{"cwd": os.TempDir(), "ephemeral": true})
	if err != nil {
		t.Fatal(err)
	}
	var created struct {
		Thread ThreadSummary `json:"thread"`
	}
	if err = json.Unmarshal(raw, &created); err != nil || created.Thread.ID == "" {
		t.Fatal("invalid created thread", err)
	}
	id := created.Thread.ID
	defer func() {
		cleanup, stop := context.WithTimeout(context.Background(), 15*time.Second)
		defer stop()
		if _, err := b.Call(cleanup, "thread/unsubscribe", map[string]any{"threadId": id}); err != nil {
			t.Errorf("release own ephemeral thread %s: %v", id, err)
		}
	}()

	for _, command := range []string{"/status", "/model"} {
		r, e := runCommand(ctx, b, Command{Thread: id, Text: command})
		if e != nil {
			t.Fatalf("%s: %v", command, e)
		}
		if r.Thread == nil || r.Thread.ID != id || r.Thread.Model == "" {
			t.Fatalf("%s missing current model", command)
		}
		if command == "/model" && len(r.Models) == 0 {
			t.Fatal("empty model catalog")
		}
	}
	if _, err = b.Call(ctx, "thread/unsubscribe", map[string]any{"threadId": id}); err != nil {
		t.Fatal(err)
	}
	// Read and resume through a new connection, as when Android returns to the foreground.
	other, err := codex.Connect(ctx, []string{executable, "app-server", "proxy"})
	if err != nil {
		t.Fatal(err)
	}
	defer other.Close()
	savedThread, err := readThread(ctx, other, savedID)
	if err != nil {
		t.Fatal(err)
	}
	raw, err = other.Call(ctx, "thread/resume", map[string]any{"threadId": savedID, "excludeTurns": true})
	if err != nil {
		t.Fatal(err)
	}
	var resumed struct {
		Model  string        `json:"model"`
		Thread ThreadSummary `json:"thread"`
	}
	if err = json.Unmarshal(raw, &resumed); err != nil || resumed.Model == "" || resumed.Thread.ID != savedID {
		t.Fatal("resume missing metadata", err)
	}
	if _, err = runCommand(ctx, other, Command{Thread: savedID, Text: "/rename Codex Dock integration check"}); err != nil {
		t.Fatal(err)
	}
	if _, err = other.Call(ctx, "thread/name/set", map[string]any{"threadId": savedID, "name": savedThread.Name}); err != nil {
		t.Fatal("restore diagnostic session title", err)
	}
	if _, err = ListSessions(ctx, other, true, ""); err != nil {
		t.Fatal(err)
	}
	if _, err = other.Call(ctx, "thread/unsubscribe", map[string]any{"threadId": savedID}); err != nil {
		t.Fatal(err)
	}
	t.Log("Live metadata, status, model catalog, rename, stored-list and reconnect APIs verified without starting a model turn")
}

// Isolated empty thread: no model turn, delete only the thread created by this test.
func TestLiveSettingsRoundTrip(t *testing.T) {
	executable := os.Getenv("CODEX_DOCK_LIVE_CODEX")
	if executable == "" {
		t.Skip("explicit live diagnostic opt-in required")
	}
	ctx, cancel := context.WithTimeout(context.Background(), 60*time.Second)
	defer cancel()
	b, err := codex.Connect(ctx, []string{executable, "app-server", "proxy"})
	if err != nil {
		t.Fatal(err)
	}
	defer b.Close()
	catalog, err := models(ctx, b)
	if err != nil {
		t.Fatal(err)
	}
	var model modelOption
	for _, m := range catalog {
		if len(m.SupportedReasoningEfforts) > 1 {
			model = m
			break
		}
	}
	if model.Model == "" {
		t.Fatal("no configurable model")
	}
	raw, err := b.Call(ctx, "thread/start", map[string]any{"cwd": os.TempDir(), "model": model.Model, "config": map[string]any{"model_reasoning_effort": model.DefaultReasoningEffort}})
	if err != nil {
		t.Fatal(err)
	}
	var created struct {
		Thread ThreadSummary `json:"thread"`
	}
	if json.Unmarshal(raw, &created) != nil || created.Thread.ID == "" {
		t.Fatal("invalid diagnostic thread")
	}
	id := created.Thread.ID
	defer func() {
		cleanup, stop := context.WithTimeout(context.Background(), 15*time.Second)
		defer stop()
		if _, e := b.Call(cleanup, "thread/delete", map[string]any{"threadId": id}); e != nil {
			t.Errorf("delete own diagnostic %s: %v", id, e)
		}
	}()
	r, err := runCommand(ctx, b, Command{Thread: id, Text: "/settings"})
	if err != nil {
		t.Fatal(err)
	}
	if len(r.Models) == 0 {
		t.Fatal("missing catalog")
	}
	option := ""
	for _, o := range model.SupportedReasoningEfforts {
		if o.ReasoningEffort != model.DefaultReasoningEffort && o.ReasoningEffort != "ultra" {
			option = o.ReasoningEffort
			break
		}
	}
	if option == "" {
		t.Fatal("no alternate reasoning option")
	}
	changed, err := runCommand(ctx, b, Command{Thread: id, Text: "/reasoning " + option})
	if err != nil {
		t.Fatalf("reasoning update/readback: %v", err)
	}
	if changed.Thread.ReasoningEffort != option {
		t.Fatal("reasoning not applied")
	}
	alternate := ""
	for _, m := range catalog {
		if m.Model != model.Model {
			alternate = m.Model
			break
		}
	}
	if alternate == "" {
		t.Fatal("no alternate model")
	}
	changed, err = runCommand(ctx, b, Command{Thread: id, Text: "/model " + alternate})
	if err != nil {
		t.Fatalf("model settings/readback: %v", err)
	}
	if changed.Thread.Model != alternate {
		t.Fatal("model not applied")
	}
	t.Log("Catalog, reasoning update/readback, model update and usage verified; no model turn started")
}

// Read-only check that completed agent answers survive the history view used by Android.
func TestLiveHistoryCompletion(t *testing.T) {
	executable := os.Getenv("CODEX_DOCK_LIVE_CODEX")
	id := os.Getenv("CODEX_DOCK_HISTORY_THREAD")
	if executable == "" || id == "" {
		t.Skip("explicit history thread required")
	}
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	b, err := codex.Connect(ctx, []string{executable, "app-server", "proxy"})
	if err != nil {
		t.Fatal(err)
	}
	defer b.Close()
	raw, err := b.Call(ctx, "thread/turns/list", map[string]any{"threadId": id, "limit": 10, "itemsView": "summary", "sortDirection": "desc"})
	if err != nil {
		t.Fatal(err)
	}
	var page struct {
		Data []struct {
			Status string `json:"status"`
			Items  []struct {
				Type  string `json:"type"`
				Phase string `json:"phase"`
				Text  string `json:"text"`
			} `json:"items"`
		} `json:"data"`
	}
	if json.Unmarshal(raw, &page) != nil {
		t.Fatal("invalid history")
	}
	answers := 0
	for _, turn := range page.Data {
		if turn.Status == "completed" {
			for _, item := range turn.Items {
				if item.Type == "agentMessage" && item.Phase == "final_answer" && item.Text != "" {
					answers++
				}
			}
		}
	}
	if answers == 0 {
		t.Fatal("history summary contains no completed final answers")
	}
	t.Logf("History view includes %d completed final answers; no conversation text logged", answers)
}

func TestLiveUsageCredits(t *testing.T) {
	executable := os.Getenv("CODEX_DOCK_LIVE_CODEX")
	if executable == "" {
		t.Skip("explicit read-only live opt-in required")
	}
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	b, err := codex.Connect(ctx, []string{executable, "app-server", "proxy"})
	if err != nil {
		t.Fatal(err)
	}
	defer b.Close()
	limits := readLimits(ctx, b)
	for _, limit := range limits {
		if limit.Credits != nil && (limit.Credits.Balance != nil || limit.Credits.Unlimited) {
			t.Log("Live quota windows and credits received; no balances logged")
			return
		}
	}
	t.Fatal("backend did not supply a credit balance")
}

// Isolated disposable conversation, no file/tool work; opt-in one minimal model turn.
func TestLiveEmptySessionFirstMessage(t *testing.T) {
	executable := os.Getenv("CODEX_DOCK_LIVE_EMPTY")
	if executable == "" {
		t.Skip("set CODEX_DOCK_LIVE_EMPTY for isolated first-message test")
	}
	ctx, cancel := context.WithTimeout(context.Background(), 90*time.Second)
	defer cancel()
	creator, err := codex.Connect(ctx, []string{executable, "app-server", "proxy"})
	if err != nil {
		t.Fatal(err)
	}
	defer creator.Close()
	created, err := CreateManagedSession(ctx, creator, workspaces.CommandManager([]string{"python3"}, t.TempDir()), Command{WorkspaceMode: "folder", FolderName: "fresh-session", Title: "Codex Dock empty-session test"})
	if err != nil {
		t.Fatal(err)
	}
	defer func() {
		cleanup, stop := context.WithTimeout(context.Background(), 10*time.Second)
		defer stop()
		_, e := ArchiveSession(cleanup, creator, created.ID)
		if e != nil {
			t.Errorf("archive own test: %v", e)
		}
		loaded, listErr := creator.Call(cleanup, "thread/loaded/list", map[string]any{})
		var ids struct {
			Data []string `json:"data"`
		}
		json.Unmarshal(loaded, &ids)
		if listErr != nil {
			t.Error("cannot verify archive visibility", listErr)
		}
		for _, id := range ids.Data {
			if id == created.ID {
				t.Error("archived thread still in loaded overview")
			}
		}
		if info, e := os.Stat(created.Cwd); e != nil || !info.IsDir() {
			t.Error("archive removed working directory")
		}
		creator.Call(cleanup, "thread/unsubscribe", map[string]any{"threadId": created.ID})
	}()
	client, err := codex.Connect(ctx, []string{executable, "app-server", "proxy"})
	if err != nil {
		t.Fatal(err)
	}
	defer client.Close()
	resumed, err := ResumeSession(ctx, client, created.ID)
	if err != nil {
		t.Fatalf("resume fresh: %v", err)
	}
	var metadata struct {
		Thread ThreadSummary `json:"thread"`
	}
	json.Unmarshal(resumed, &metadata)
	if metadata.Thread.Name != "Codex Dock empty-session test" {
		t.Fatal("title did not persist")
	}
	history, err := ReadHistory(ctx, client, created.ID, "")
	if err != nil {
		t.Fatalf("initial history: %v", err)
	}
	var page struct {
		Data []json.RawMessage `json:"data"`
	}
	json.Unmarshal(history, &page)
	if len(page.Data) != 0 {
		t.Fatal("new history not empty")
	}
	raw, err := client.Call(ctx, "turn/start", map[string]any{"threadId": created.ID, "input": []map[string]any{{"type": "text", "text": "Reply with exactly OK. Do not use tools."}}})
	if err != nil {
		t.Fatalf("first message: %v", err)
	}
	var turn struct {
		Turn struct {
			ID string `json:"id"`
		} `json:"turn"`
	}
	json.Unmarshal(raw, &turn)
	if turn.Turn.ID == "" {
		t.Fatal("missing turn")
	}
	for {
		select {
		case ev := <-client.EventsChan():
			if ev.Method == "turn/completed" {
				var completed struct {
					ThreadID string `json:"threadId"`
					Turn     struct {
						ID     string `json:"id"`
						Status string `json:"status"`
					} `json:"turn"`
				}
				if json.Unmarshal(ev.Params, &completed) != nil || completed.ThreadID != created.ID || completed.Turn.ID != turn.Turn.ID {
					continue
				}
				if completed.Turn.Status != "completed" {
					t.Fatalf("first turn ended with status %q", completed.Turn.Status)
				}
				history, err = ReadHistory(ctx, client, created.ID, "")
				if err != nil {
					t.Fatal(err)
				}
				json.Unmarshal(history, &page)
				if len(page.Data) == 0 {
					t.Fatal("first message missing from history")
				}
				t.Log("Fresh thread reopened on another connection, title persisted, first turn completed and history readable")
				return
			}
		case <-ctx.Done():
			t.Fatal("first turn completion not received")
		}
	}
}
