package dock

import (
	"context"
	"encoding/json"
	"errors"
	"strings"
	"testing"
)

type startBackend struct {
	fake
	calls   []requestCall
	failure bool
}

func (b *startBackend) Call(_ context.Context, m string, p any) (json.RawMessage, error) {
	b.calls = append(b.calls, requestCall{m, p})
	if b.failure {
		return nil, errors.New("start failed")
	}
	return json.RawMessage(`{"thread":{"id":"new-thread","cwd":"/work","status":{"type":"idle"}}}`), nil
}
func TestCreatePersistentThreadWithoutModelTurnOrPermissionOverride(t *testing.T) {
	b := &startBackend{}
	s, e := CreateSession(context.Background(), b, "/work/./project/..")
	if e != nil || s.ID != "new-thread" {
		t.Fatalf("%+v %v", s, e)
	}
	if len(b.calls) != 2 || b.calls[0].Method != "thread/start" || b.calls[1].Method != "thread/name/set" {
		t.Fatal(b.calls)
	}
	if b.calls[1].Params.(map[string]any)["name"] != "work" {
		t.Fatal("default title is not folder name")
	}
	p := b.calls[0].Params.(map[string]any)
	if p["cwd"] != "/work" || p["ephemeral"] != false || len(p) != 3 || p["historyMode"] != "legacy" {
		t.Fatal(p)
	}
}
func TestCreateRejectsInvalidPathsWithoutBackendCall(t *testing.T) {
	for _, cwd := range []string{"", "relative", "~/work", "C:\\work", "/bad\npath", "/bad\x00path", "/" + strings.Repeat("a", 4096)} {
		b := &startBackend{}
		if _, e := CreateSession(context.Background(), b, cwd); e == nil || len(b.calls) != 0 {
			t.Fatalf("invalid path accepted")
		}
	}
}
func TestCreateDoesNotRetryFailure(t *testing.T) {
	b := &startBackend{failure: true}
	if _, e := CreateSession(context.Background(), b, "/work"); e == nil || len(b.calls) != 1 {
		t.Fatal("failure retried or hidden")
	}
}
