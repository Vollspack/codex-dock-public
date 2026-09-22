package workspaces

import (
	"context"
	"encoding/json"
	"os"
	"os/exec"
	"path/filepath"
	"testing"
)

func runGit(t *testing.T, root string, args ...string) string {
	t.Helper()
	c := exec.Command("git", append([]string{"-C", root}, args...)...)
	out, e := c.CombinedOutput()
	if e != nil {
		t.Fatalf("git: %v %s", e, out)
	}
	return string(out)
}
func TestFoldersAndRealGitWorktree(t *testing.T) {
	root := t.TempDir()
	repo := filepath.Join(root, "project")
	os.Mkdir(repo, 0700)
	runGit(t, repo, "init", "-b", "main")
	runGit(t, repo, "-c", "user.name=Test", "-c", "user.email=test@example.invalid", "commit", "--allow-empty", "-m", "Initial")
	m := CommandManager([]string{"python3"}, root)
	ctx := context.Background()
	raw, e := m(ctx, Request{Action: "list"})
	if e != nil {
		t.Fatal(e)
	}
	var list struct {
		Repositories []string `json:"repositories"`
	}
	json.Unmarshal(raw, &list)
	if len(list.Repositories) != 1 || list.Repositories[0] != repo {
		t.Fatal(string(raw))
	}
	if _, e = m(ctx, Request{Action: "prepare", Cwd: filepath.Join(root, "missing")}); e == nil {
		t.Fatal("missing directory accepted")
	}
	if _, e = m(ctx, Request{Action: "prepare", Mode: "folder", Name: "../escape"}); e == nil {
		t.Fatal("traversal accepted")
	}
	if _, e = m(ctx, Request{Action: "prepare", Mode: "folder", Name: "notes"}); e != nil {
		t.Fatal(e)
	}
	notes := filepath.Join(root, "worktrees", "notes")
	os.WriteFile(filepath.Join(notes, "keep"), []byte("preserve"), 0600)
	if _, e = m(ctx, Request{Action: "prepare", Mode: "folder", Name: "notes"}); e == nil {
		t.Fatal("existing target accepted")
	}
	q := Request{Action: "prepare", Mode: "worktree", Name: "feature", Repository: repo, BaseBranch: "main", Branch: "feature/test"}
	if _, e = m(ctx, q); e != nil {
		t.Fatal(e)
	}
	target := filepath.Join(root, "worktrees", "feature")
	if _, e = os.Stat(filepath.Join(target, ".git")); e != nil {
		t.Fatal(e)
	}
	if got := runGit(t, target, "branch", "--show-current"); got != "feature/test\n" {
		t.Fatal(got)
	}
	q.Name = "another"
	if _, e = m(ctx, q); e == nil {
		t.Fatal("existing branch overwritten")
	}
	if data, e := os.ReadFile(filepath.Join(notes, "keep")); e != nil || string(data) != "preserve" {
		t.Fatal("existing files changed")
	}
}
func TestRejectSymlinkCreationRoot(t *testing.T) {
	root := t.TempDir()
	outside := t.TempDir()
	if e := os.Symlink(outside, filepath.Join(root, "worktrees")); e != nil {
		t.Fatal(e)
	}
	_, e := CommandManager([]string{"python3"}, root)(context.Background(), Request{Action: "prepare", Mode: "folder", Name: "escape"})
	if e == nil {
		t.Fatal("symlink root accepted")
	}
}
