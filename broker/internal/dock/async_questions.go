package dock

import (
	"codexdock/internal/codex"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"strconv"
	"strings"
)

type asyncQuestion struct {
	Title   string   `json:"title"`
	Options []string `json:"options"`
}
type asyncItem struct {
	Type      string          `json:"type"`
	ID        string          `json:"id"`
	Delivery  string          `json:"delivery"`
	Questions []asyncQuestion `json:"questions"`
}

func parseAsync(raw json.RawMessage) (asyncItem, bool) {
	var a asyncItem
	if json.Unmarshal(raw, &a) != nil || a.Type != "agentMessage" || a.Delivery != "async" || a.ID == "" || len(a.Questions) < 1 || len(a.Questions) > 10 {
		return a, false
	}
	for _, q := range a.Questions {
		if strings.TrimSpace(q.Title) == "" || len(q.Title) > 16000 || len(q.Options) > 30 {
			return a, false
		}
		for _, v := range q.Options {
			if len(v) > 4000 {
				return a, false
			}
		}
	}
	return a, true
}

// Saved alongside device identity, using its existing encrypted, atomic store.
// No question or answer text is duplicated here. Reservation precedes model input.
func (i *Identity) asyncStates(thread string) map[string]string {
	i.mu.Lock()
	defer i.mu.Unlock()
	out := map[string]string{}
	for key, state := range i.AsyncAnswers {
		if strings.HasPrefix(key, thread+"\n") {
			out[strings.TrimPrefix(key, thread+"\n")] = state
		}
	}
	return out
}
func (i *Identity) reserveAsync(thread, id string) error {
	i.mu.Lock()
	defer i.mu.Unlock()
	if i.AsyncAnswers == nil {
		i.AsyncAnswers = map[string]string{}
	}
	key := thread + "\n" + id
	if i.AsyncAnswers[key] != "" {
		return userError("Diese Rückfrage wurde bereits bearbeitet oder ihr Versand ist unklar. Verlauf prüfen; nicht erneut senden.")
	}
	if len(i.AsyncAnswers) >= 10000 {
		return userError("Speicher für Antwortstatus voll; keine Antwort gesendet")
	}
	i.AsyncAnswers[key] = "uncertain"
	if err := i.save(); err != nil {
		delete(i.AsyncAnswers, key)
		return errors.New("answer reservation could not be saved")
	}
	return nil
}
func (i *Identity) finishAsync(thread, id, state string) error {
	i.mu.Lock()
	defer i.mu.Unlock()
	key := thread + "\n" + id
	old := i.AsyncAnswers[key]
	if i.AsyncAnswers == nil {
		i.AsyncAnswers = map[string]string{}
	}
	if old == "" && len(i.AsyncAnswers) >= 10000 {
		return errors.New("answer state full")
	}
	i.AsyncAnswers[key] = state
	if err := i.save(); err != nil {
		if old == "" {
			delete(i.AsyncAnswers, key)
		} else {
			i.AsyncAnswers[key] = old
		}
		return err
	}
	return nil
}

// Fetch typed items; summary turns omit intermediate async questions entirely.
func readTurnItems(ctx context.Context, b Backend, thread, turn string) ([]json.RawMessage, error) {
	var items []json.RawMessage
	cursor := ""
	seen := map[string]bool{}
	for page := 0; page < 128; page++ {
		p := map[string]any{"threadId": thread, "turnId": turn, "limit": 32, "sortDirection": "asc"}
		if cursor != "" {
			p["cursor"] = cursor
		}
		raw, err := b.Call(ctx, "thread/items/list", p)
		if errors.Is(err, codex.ErrMethodUnsupported) {
			return readLegacyTurnItems(ctx, b, thread, turn)
		}
		if err != nil {
			return nil, err
		}
		var result struct {
			Data []struct {
				TurnID string          `json:"turnId"`
				Item   json.RawMessage `json:"item"`
			} `json:"data"`
			NextCursor *string `json:"nextCursor"`
		}
		if err = json.Unmarshal(raw, &result); err != nil {
			return nil, err
		}
		for _, row := range result.Data {
			if row.TurnID != turn {
				return nil, errors.New("wrong turn in history")
			}
			items = append(items, row.Item)
		}
		if result.NextCursor == nil || *result.NextCursor == "" {
			return items, nil
		}
		cursor = *result.NextCursor
		if seen[cursor] {
			return nil, errors.New("repeated item cursor")
		}
		seen[cursor] = true
	}
	return nil, errors.New("turn item pagination limit")
}

// Legacy histories expose full typed items through turn pages, not items/list.
func readLegacyTurnItems(ctx context.Context, b Backend, thread, turn string) ([]json.RawMessage, error) {
	cursor := ""
	seen := map[string]bool{}
	for n := 0; n < 128; n++ {
		p := map[string]any{"threadId": thread, "limit": 10, "itemsView": "full", "sortDirection": "desc"}
		if cursor != "" {
			p["cursor"] = cursor
		}
		raw, err := b.Call(ctx, "thread/turns/list", p)
		if err != nil {
			return nil, err
		}
		var r struct {
			Data []struct {
				ID    string            `json:"id"`
				Items []json.RawMessage `json:"items"`
			} `json:"data"`
			NextCursor *string `json:"nextCursor"`
		}
		if err = json.Unmarshal(raw, &r); err != nil {
			return nil, err
		}
		for _, t := range r.Data {
			if t.ID == turn {
				return t.Items, nil
			}
		}
		if r.NextCursor == nil || *r.NextCursor == "" {
			return nil, userError("Rückfrage nicht mehr im Verlauf verfügbar")
		}
		cursor = *r.NextCursor
		if seen[cursor] {
			return nil, errors.New("repeated turn cursor")
		}
		seen[cursor] = true
	}
	return nil, errors.New("question turn pagination limit")
}
func asyncKey(turn, id string) string { return turn + "\n" + id }
func (s *Server) questionItem(ctx context.Context, b Backend, cmd Command) (asyncItem, error) {
	if cmd.Turn == "" || cmd.Request == "" {
		return asyncItem{}, userError("Rückfrage ohne gültige Zuordnung")
	}
	items, err := readTurnItems(ctx, b, cmd.Thread, cmd.Turn)
	if err != nil {
		return asyncItem{}, err
	}
	for _, raw := range items {
		if a, ok := parseAsync(raw); ok && a.ID == cmd.Request {
			return a, nil
		}
	}
	return asyncItem{}, userError("Diese strukturierte Rückfrage ist nicht mehr verfügbar")
}
func (s *Server) answerAsync(ctx context.Context, b Backend, cmd Command) (any, error) {
	a, err := s.questionItem(ctx, b, cmd)
	if err != nil {
		return nil, err
	}
	key := asyncKey(cmd.Turn, a.ID)
	if cmd.Action == "dismiss_async" {
		err = s.Identity.finishAsync(cmd.Thread, key, "dismissed")
		return map[string]any{"questionId": key, "state": "dismissed"}, err
	}
	if len(cmd.Answers) != len(a.Questions) {
		return nil, userError("Bitte jede Frage beantworten")
	}
	var text strings.Builder
	fmt.Fprintf(&text, "Antwort auf deine Rückfrage (ID %s):\n", a.ID)
	for n, q := range a.Questions {
		v, ok := cmd.Answers[strconv.Itoa(n)]
		if !ok || strings.TrimSpace(v) == "" || len(v) > 8000 {
			return nil, userError("Antwort fehlt oder ist zu lang")
		}
		fmt.Fprintf(&text, "\nFrage: %s\nAntwort: %s\n", q.Title, v)
	}
	if text.Len() > 32000 {
		return nil, userError("Antworten sind zusammen zu lang")
	}
	if err = s.Identity.reserveAsync(cmd.Thread, key); err != nil {
		return nil, err
	}
	// turn/start also steers an active turn, without overriding model or permissions.
	_, err = b.Call(ctx, "turn/start", map[string]any{"threadId": cmd.Thread, "clientUserMessageId": "dock-async-" + Fingerprint([]byte(cmd.Thread+"\n"+key)), "input": []map[string]string{{"type": "text", "text": text.String()}}})
	if err != nil {
		return nil, userError("Antwortzustellung unklar. Bitte Verlauf prüfen. Die Antwort wird nicht automatisch erneut gesendet.")
	}
	if err = s.Identity.finishAsync(cmd.Thread, key, "answered"); err != nil {
		return nil, userError("Antwort übermittelt, Status konnte nicht gespeichert werden. Nicht erneut senden; Verlauf prüfen.")
	}
	return map[string]any{"questionId": key, "state": "answered"}, nil
}

// Reuse full legacy turn pages within one history request; do not cache across updates.
type questionHistoryCache struct {
	Backend
	pages map[string]json.RawMessage
}

func (b *questionHistoryCache) Call(ctx context.Context, m string, p any) (json.RawMessage, error) {
	if m != "thread/turns/list" {
		return b.Backend.Call(ctx, m, p)
	}
	encoded, _ := json.Marshal(p)
	key := string(encoded)
	if raw, ok := b.pages[key]; ok {
		return raw, nil
	}
	raw, err := b.Backend.Call(ctx, m, p)
	if err == nil {
		b.pages[key] = raw
	}
	return raw, err
}
func (s *Server) historyWithQuestions(ctx context.Context, b Backend, thread, cursor string) (json.RawMessage, error) {
	b = &questionHistoryCache{Backend: b, pages: map[string]json.RawMessage{}}
	raw, err := ReadHistory(ctx, b, thread, cursor)
	if err != nil {
		return nil, err
	}
	var page map[string]json.RawMessage
	if err = json.Unmarshal(raw, &page); err != nil {
		return nil, err
	}
	var turns []map[string]json.RawMessage
	if err = json.Unmarshal(page["data"], &turns); err != nil {
		return nil, err
	}
	states := s.Identity.asyncStates(thread)
	for _, turn := range turns {
		var id string
		json.Unmarshal(turn["id"], &id)
		if id == "" {
			return nil, errors.New("missing turn id")
		}
		full, err := readTurnItems(ctx, b, thread, id)
		if err != nil {
			return nil, err
		}
		var summary []json.RawMessage
		json.Unmarshal(turn["items"], &summary)
		wanted := map[string]json.RawMessage{}
		for _, r := range summary {
			var v struct {
				ID string `json:"id"`
			}
			json.Unmarshal(r, &v)
			wanted[v.ID] = r
		}
		merged := []json.RawMessage{}
		for _, r := range full {
			var v struct {
				ID string `json:"id"`
			}
			json.Unmarshal(r, &v)
			if a, ok := parseAsync(r); ok {
				var obj map[string]any
				json.Unmarshal(r, &obj)
				obj["dockAnswerState"] = states[asyncKey(id, a.ID)]
				r, _ = json.Marshal(obj)
				merged = append(merged, r)
				delete(wanted, v.ID)
			} else if old, ok := wanted[v.ID]; ok {
				merged = append(merged, old)
				delete(wanted, v.ID)
			}
		}
		// Keep summary items even if the turn gained items during pagination.
		for _, r := range summary {
			var v struct {
				ID string `json:"id"`
			}
			json.Unmarshal(r, &v)
			if _, ok := wanted[v.ID]; ok {
				merged = append(merged, r)
			}
		}
		turn["items"], _ = json.Marshal(merged)
	}
	page["data"], _ = json.Marshal(turns)
	page["asyncStates"], _ = json.Marshal(states)
	return json.Marshal(page)
}
