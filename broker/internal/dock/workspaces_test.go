package dock

import (
	"codexdock/internal/workspaces"
	"context"
	"encoding/json"
	"errors"
	"testing"
)

func TestManagedCreateStopsBeforeThreadOnMissingFolder(t *testing.T) {
	b := &startBackend{}
	m := func(context.Context, workspaces.Request) (json.RawMessage, error) {
		return nil, errors.New("missing folder")
	}
	if _, e := CreateManagedSession(context.Background(), b, m, Command{Cwd: "/missing"}); e == nil || len(b.calls) != 0 {
		t.Fatal("created session with missing folder")
	}
}
func TestManagedCreateUsesPreparedPath(t *testing.T) {
	b := &startBackend{}
	m := func(_ context.Context, r workspaces.Request) (json.RawMessage, error) {
		if r.Action != "prepare" || r.Mode != "folder" {
			t.Fatal(r)
		}
		return json.RawMessage(`{"cwd":"/work/new"}`), nil
	}
	if _, e := CreateManagedSession(context.Background(), b, m, Command{WorkspaceMode: "folder", FolderName: "new", Cwd: "/ignored"}); e != nil {
		t.Fatal(e)
	}
	if b.calls[0].Params.(map[string]any)["cwd"] != "/work/new" {
		t.Fatal("unverified path used")
	}
}
func TestArchiveBlocksActiveAndUsesOnlyThreadArchive(t *testing.T) {
	for _, active := range []bool{true, false} {
		b := &commandBackend{active: active}
		_, e := ArchiveSession(context.Background(), b, "test-thread")
		if active {
			if e == nil || len(b.log) != 1 {
				t.Fatal("active archived")
			}
		} else {
			if e != nil || len(b.log) != 2 || b.log[1].Method != "thread/archive" {
				t.Fatal("incorrect archive", e)
			}
		}
	}
}
