package dock

import (
	"codexdock/internal/codex"
	"codexdock/internal/workspaces"
	"context"
	"encoding/json"
	"os"
	"strings"
	"testing"
	"time"
)

// Explicit opt-in: two short model turns in a disposable thread, never an existing conversation.
func TestLiveAsyncQuestionRoundTrip(t *testing.T) {
	exe := os.Getenv("CODEX_DOCK_LIVE_ASYNC")
	if exe == "" {
		t.Skip("explicit isolated async live test opt-in required")
	}
	ctx, cancel := context.WithTimeout(context.Background(), 150*time.Second)
	defer cancel()
	b, err := codex.Connect(ctx, []string{exe, "app-server", "proxy"})
	if err != nil {
		t.Fatal(err)
	}
	defer b.Close()
	created, err := CreateManagedSession(ctx, b, workspaces.CommandManager([]string{"python3"}, t.TempDir()), Command{WorkspaceMode: "folder", FolderName: "async-test", Title: "Codex Dock async question test"})
	if err != nil {
		t.Fatal(err)
	}
	defer func() {
		c, stop := context.WithTimeout(context.Background(), 15*time.Second)
		defer stop()
		if _, e := ArchiveSession(c, b, created.ID); e != nil {
			t.Errorf("archive own async test: %v", e)
		}
	}()
	wait := func() {
		t.Helper()
		for {
			select {
			case ev := <-b.EventsChan():
				if ev.Method == "turn/completed" {
					var p struct {
						ThreadID string `json:"threadId"`
						Turn     struct {
							Status string `json:"status"`
						} `json:"turn"`
					}
					json.Unmarshal(ev.Params, &p)
					if p.ThreadID == created.ID {
						if p.Turn.Status != "completed" {
							t.Fatalf("test turn %s", p.Turn.Status)
						}
						return
					}
				}
			case <-ctx.Done():
				t.Fatal("test turn timed out")
			}
		}
	}
	_, err = b.Call(ctx, "turn/start", map[string]any{"threadId": created.ID, "input": []map[string]string{{"type": "text", "text": "This is an isolated UI integration test. Use functions.request_user_input_async to ask exactly one question titled 'Which test option?' with options ALPHA and BETA. Do not use any other tools or modify files. Then finish immediately with 'Question sent'. When a later user message answers the question, reply exactly 'Answer received' without tools."}}})
	if err != nil {
		t.Fatal(err)
	}
	wait()
	var saved []byte
	identity, err := NewIdentity(nil, func(v []byte) error { saved = append([]byte{}, v...); return nil })
	if err != nil {
		t.Fatal(err)
	}
	s := NewServer(identity, nil)
	raw, err := s.historyWithQuestions(ctx, b, created.ID, "")
	if err != nil {
		t.Fatal(err)
	}
	var page struct {
		Data []struct {
			ID    string            `json:"id"`
			Items []json.RawMessage `json:"items"`
		} `json:"data"`
	}
	json.Unmarshal(raw, &page)
	var q asyncItem
	var turn string
	for _, t0 := range page.Data {
		for _, item := range t0.Items {
			if a, ok := parseAsync(item); ok {
				q = a
				turn = t0.ID
			}
		}
	}
	if q.ID == "" {
		t.Fatal("model did not emit typed async question; no success assumed")
	}
	cmd := Command{Action: "async_answer", Thread: created.ID, Turn: turn, Request: q.ID, Answers: map[string]string{"0": "ALPHA"}}
	if _, err = s.answerAsync(ctx, b, cmd); err != nil {
		t.Fatal(err)
	}
	wait()
	restored, err := NewIdentity(saved, nil)
	if err != nil {
		t.Fatal(err)
	}
	s = NewServer(restored, nil)
	if _, err = s.answerAsync(ctx, b, cmd); err == nil {
		t.Fatal("duplicate after restart accepted")
	}
	raw, err = s.historyWithQuestions(ctx, b, created.ID, "")
	if err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(string(raw), "Answer received") || !strings.Contains(string(raw), "ALPHA") || !strings.Contains(string(raw), `"dockAnswerState":"answered"`) {
		t.Fatal("reply or durable answer state missing")
	}
	t.Log("Typed question restored from history, contextual response accepted and completed, answered state survives identity reload, duplicate blocked")
}

// Read-only native paginated history verification, including the originally missing question.
func TestLiveExistingAsyncHistory(t *testing.T) {
	exe := os.Getenv("CODEX_DOCK_LIVE_ASYNC")
	id := os.Getenv("CODEX_DOCK_ASYNC_HISTORY_THREAD")
	if exe == "" || id == "" {
		t.Skip("explicit read-only native history opt-in required")
	}
	ctx, cancel := context.WithTimeout(context.Background(), 60*time.Second)
	defer cancel()
	b, e := codex.Connect(ctx, []string{exe, "app-server", "proxy"})
	if e != nil {
		t.Fatal(e)
	}
	defer b.Close()
	s := NewServer(identity(t), nil)
	cursor := ""
	for n := 0; n < 10; n++ {
		raw, e := s.historyWithQuestions(ctx, b, id, cursor)
		if e != nil {
			t.Fatal(e)
		}
		var p struct {
			Data []struct {
				Items []json.RawMessage `json:"items"`
			} `json:"data"`
			NextCursor *string `json:"nextCursor"`
		}
		json.Unmarshal(raw, &p)
		for _, turn := range p.Data {
			for _, item := range turn.Items {
				if _, ok := parseAsync(item); ok {
					t.Log("Structured async question present in real paginated history; no message sent")
					return
				}
			}
		}
		if p.NextCursor == nil || *p.NextCursor == "" {
			break
		}
		cursor = *p.NextCursor
	}
	t.Fatal("no structured question found in history")
}
