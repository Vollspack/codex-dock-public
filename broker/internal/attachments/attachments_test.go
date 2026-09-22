package attachments

import (
	"bytes"
	"context"
	"encoding/base64"
	"image"
	"image/png"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func upload(name string, data []byte) Upload {
	return Upload{Name: name, MIME: "application/octet-stream", Data: base64.StdEncoding.EncodeToString(data)}
}
func TestImagesAndFilesBecomeDistinctInputs(t *testing.T) {
	var picture bytes.Buffer
	png.Encode(&picture, image.NewRGBA(image.Rect(0, 0, 2, 2)))
	calls := 0
	input, err := Input(context.Background(), "Bitte prüfen", []Upload{upload("screen.png", picture.Bytes()), upload("notes.txt", []byte("notes"))}, func(_ context.Context, files []File) ([]string, error) {
		calls++
		if !files[0].Image || files[1].Image {
			t.Fatal("image detection trusted supplied MIME")
		}
		return []string{"/test/screen.png", "/test/notes.txt"}, nil
	})
	if err != nil || calls != 1 || len(input) != 4 {
		t.Fatalf("input=%v error=%v", input, err)
	}
	if input[2].(map[string]string)["type"] != "localImage" {
		t.Fatal("image missing")
	}
}
func TestRejectsMalformedBeforeWriting(t *testing.T) {
	valid := upload("ok.txt", []byte("x"))
	cases := [][]Upload{{upload("../evil", []byte("x"))}, {upload("a\\evil", []byte("x"))}, {upload("x", nil)}, {{Name: "x", Data: "!!!!"}}, {valid, valid, valid, valid}, {upload("big", make([]byte, MaxBytes+1))}, {upload("a", make([]byte, MaxBytes)), valid}, {upload("broken.png", []byte("\x89PNG\r\n\x1a\ninvalid"))}}
	for i, c := range cases {
		called := false
		_, err := Input(context.Background(), "", c, func(context.Context, []File) ([]string, error) { called = true; return nil, nil })
		if err == nil || called {
			t.Fatalf("case %d was written or accepted", i)
		}
	}
}
func TestFileOnlyAndLegacyText(t *testing.T) {
	if _, err := Input(context.Background(), "hello", nil, nil); err != nil {
		t.Fatal(err)
	}
	if _, err := Input(context.Background(), "", nil, nil); err == nil {
		t.Fatal("empty accepted")
	}
	in, err := Input(context.Background(), "", []Upload{upload("x.txt", []byte("x"))}, func(context.Context, []File) ([]string, error) { return []string{"/test/x.txt"}, nil })
	if err != nil || len(in) != 1 {
		t.Fatal(err)
	}
}
func TestPythonStoreBytesPermissionsAndQuota(t *testing.T) {
	root := filepath.Join(t.TempDir(), "uploads")
	store := CommandStore([]string{"python3"}, root)
	content := []byte("binary\x00payload\xff")
	paths, err := store(context.Background(), []File{{Name: "sample.bin", Data: content}, {Name: "sample.bin", Data: []byte("second")}})
	if err != nil {
		t.Fatal(err)
	}
	if len(paths) != 2 || paths[0] == paths[1] {
		t.Fatal("colliding paths")
	}
	got, err := os.ReadFile(paths[0])
	if err != nil || !bytes.Equal(got, content) {
		t.Fatal("bytes changed", err)
	}
	for _, p := range paths {
		info, err := os.Stat(p)
		if err != nil || info.Mode().Perm() != 0600 {
			t.Fatal("file permissions", err)
		}
		dir, _ := os.Stat(filepath.Dir(p))
		if dir.Mode().Perm() != 0700 {
			t.Fatal("directory permissions")
		}
	}
	huge, err := os.Create(filepath.Join(filepath.Dir(paths[0]), "quota"))
	if err != nil {
		t.Fatal(err)
	}
	huge.Truncate(256 << 20)
	huge.Close()
	if _, err := store(context.Background(), []File{{Name: "x", Data: []byte("x")}}); err == nil {
		t.Fatal("quota bypassed")
	}
}
func TestSymlinkStoreRejected(t *testing.T) {
	root := t.TempDir()
	link := filepath.Join(root, "link")
	if err := os.Symlink(root, link); err != nil {
		t.Fatal(err)
	}
	if _, err := CommandStore([]string{"python3"}, link)(context.Background(), []File{{Name: "x", Data: []byte("x")}}); err == nil {
		t.Fatal("symlink accepted")
	}
}
func TestSanitizesNamesWithoutShellInterpretation(t *testing.T) {
	files, err := Decode([]Upload{upload("$(touch evil); x.txt", []byte("safe"))})
	if err != nil {
		t.Fatal(err)
	}
	if strings.ContainsAny(files[0].Name, "$();") {
		t.Fatal("unsafe filename")
	}
}
