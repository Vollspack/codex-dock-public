package dock

import (
	"codexdock/internal/codex"
	"context"
	"encoding/json"
	"errors"
	"testing"
)

type emptyBackend struct {
	commandBackend
	historyError error
	resumeError  error
}

func (b *emptyBackend) Call(ctx context.Context, m string, p any) (json.RawMessage, error) {
	if m == "thread/resume" {
		return nil, b.resumeError
	}
	if m == "thread/turns/list" {
		return nil, b.historyError
	}
	return b.commandBackend.Call(ctx, m, p)
}
func TestMissingOrCorruptHistoryDoesNotBecomeEmptySession(t *testing.T) {
	for _, failure := range []error{codex.ErrThreadUnavailable, errors.New("corrupt history"), context.DeadlineExceeded} {
		b := &emptyBackend{historyError: failure, resumeError: codex.ErrThreadUnavailable}
		if _, e := ResumeSession(context.Background(), b, "test-thread"); e == nil {
			t.Fatal("missing history accepted")
		}
		if _, e := ReadHistory(context.Background(), b, "test-thread", ""); e == nil {
			t.Fatal("history failure hidden")
		}
	}
}
func TestExplicitTitleIsPersistedAndValidatedBeforeCreation(t *testing.T) {
	b := &startBackend{}
	_, e := CreateSession(context.Background(), b, "/work", "My session")
	if e != nil {
		t.Fatal(e)
	}
	if b.calls[1].Params.(map[string]any)["name"] != "My session" {
		t.Fatal("title lost")
	}
	b = &startBackend{}
	_, e = CreateSession(context.Background(), b, "/work", "bad\ntitle")
	if e == nil || len(b.calls) != 0 {
		t.Fatal("invalid title caused creation")
	}
}
