//go:build windows

package attachments

import (
	"codexdock/internal/childprocess"
	"context"
	"crypto/rand"
	"crypto/sha256"
	"encoding/hex"
	"os"
	"os/exec"
	"strings"
	"testing"
	"time"
)

func TestWSLUpload(t *testing.T) {
	if os.Getenv("DOCK_TEST_WSL") != "1" {
		t.Skip("set DOCK_TEST_WSL=1 for real WSL integration")
	}
	token := make([]byte, 12)
	rand.Read(token)
	root := "/tmp/codex-dock-upload-test-" + hex.EncodeToString(token)
	defer func() {
		cmd := exec.Command("wsl.exe", "--exec", "python3", "-c", "import shutil,sys; shutil.rmtree(sys.argv[1],ignore_errors=True)", root)
		childprocess.IsolateConsole(cmd)
		if err := cmd.Run(); err != nil {
			t.Error("cleanup", err)
		}
	}()
	ctx, cancel := context.WithTimeout(context.Background(), 20*time.Second)
	defer cancel()
	data := []byte("upload integration\x00\xff")
	paths, err := CommandStore([]string{"wsl.exe", "--exec", "python3"}, root)(ctx, []File{{Name: "sample.bin", Data: data}})
	if err != nil || len(paths) != 1 {
		t.Fatal("Windows to WSL upload", err)
	}
	cmd := exec.CommandContext(ctx, "wsl.exe", "--exec", "python3", "-c", "import hashlib,pathlib,sys; p=pathlib.Path(sys.argv[1]); print(hashlib.sha256(p.read_bytes()).hexdigest()); print(oct(p.stat().st_mode & 0o777))", paths[0])
	childprocess.IsolateConsole(cmd)
	out, err := cmd.Output()
	hash := sha256.Sum256(data)
	if err != nil || strings.TrimSpace(string(out)) != hex.EncodeToString(hash[:])+"\n0o600" {
		t.Fatal("bytes or permissions differ", err)
	}
}
