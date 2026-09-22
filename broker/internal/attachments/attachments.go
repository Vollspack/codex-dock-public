package attachments

import (
	"bytes"
	"codexdock/internal/childprocess"
	"context"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"image"
	_ "image/gif"
	_ "image/jpeg"
	_ "image/png"
	"net/http"
	"os/exec"
	"path"
	"strings"
	"unicode"
)

const MaxBytes = 6 << 20
const MaxCount = 3
const MaxMessage = (8 << 20) + (128 << 10)

type Upload struct {
	Name string `json:"name"`
	MIME string `json:"mime"`
	Data string `json:"data"`
}
type File struct {
	Name  string `json:"name"`
	Data  []byte `json:"data"`
	Image bool   `json:"-"`
}
type Store func(context.Context, []File) ([]string, error)

func Decode(in []Upload) ([]File, error) {
	if len(in) > MaxCount {
		return nil, errors.New("too many attachments")
	}
	var files []File
	total := 0
	for _, a := range in {
		if len(a.Name) == 0 || len(a.Name) > 512 || strings.ContainsAny(a.Name, "/\\\x00\r\n") || a.Name == "." || a.Name == ".." || len(a.MIME) > 100 || len(a.Data) > base64.StdEncoding.EncodedLen(MaxBytes) {
			return nil, errors.New("invalid attachment")
		}
		data, err := base64.StdEncoding.Strict().DecodeString(a.Data)
		total += len(data)
		if err != nil || len(data) == 0 || total > MaxBytes {
			return nil, errors.New("attachment too large or invalid")
		}
		name := strings.Map(func(r rune) rune {
			if unicode.IsLetter(r) || unicode.IsDigit(r) || strings.ContainsRune("._- ", r) {
				return r
			}
			return '_'
		}, a.Name)
		name = strings.Trim(name, " .")
		for len(name) > 160 {
			r := []rune(name)
			name = string(r[:len(r)-1])
		}
		if name == "" {
			name = "attachment"
		}
		mime := http.DetectContentType(data)
		picture := mime == "image/png" || mime == "image/jpeg" || mime == "image/gif"
		if picture {
			cfg, _, err := image.DecodeConfig(bytes.NewReader(data))
			if err != nil || cfg.Width <= 0 || cfg.Height <= 0 || int64(cfg.Width)*int64(cfg.Height) > 40000000 {
				return nil, errors.New("invalid or oversized image")
			}
		}
		files = append(files, File{Name: name, Data: data, Image: picture})
	}
	return files, nil
}
func Input(ctx context.Context, text string, in []Upload, store Store) ([]any, error) {
	files, err := Decode(in)
	if err != nil {
		return nil, err
	}
	result := []any{}
	if strings.TrimSpace(text) != "" {
		result = append(result, map[string]string{"type": "text", "text": text})
	}
	if len(files) == 0 {
		if len(result) == 0 {
			return nil, errors.New("empty message")
		}
		return result, nil
	}
	if store == nil {
		return nil, errors.New("attachments unavailable")
	}
	paths, err := store(ctx, files)
	if err != nil {
		return nil, err
	}
	if len(paths) != len(files) {
		return nil, errors.New("invalid storage response")
	}
	for i, file := range files {
		if !path.IsAbs(paths[i]) || strings.ContainsAny(paths[i], "\r\n\x00") {
			return nil, errors.New("invalid attachment path")
		}
		result = append(result, map[string]string{"type": "text", "text": fmt.Sprintf("Dateianhang %q: %q", file.Name, paths[i])})
		if file.Image {
			result = append(result, map[string]string{"type": "localImage", "path": paths[i]})
		}
	}
	return result, nil
}

// The script is fixed; file names and bytes are passed as JSON on stdin, never shell code.
func CommandStore(prefix []string, root string) Store {
	return func(ctx context.Context, files []File) ([]string, error) {
		data, err := json.Marshal(files)
		if err != nil {
			return nil, err
		}
		if len(prefix) == 0 {
			return nil, errors.New("missing storage command")
		}
		args := append(append([]string{}, prefix[1:]...), "-c", storeScript, root)
		cmd := exec.CommandContext(ctx, prefix[0], args...)
		childprocess.IsolateConsole(cmd)
		cmd.Stdin = bytes.NewReader(data)
		out, err := cmd.Output()
		if err != nil {
			return nil, errors.New("attachment storage failed (Python 3 and free space required)")
		}
		var paths []string
		err = json.Unmarshal(out, &paths)
		return paths, err
	}
}

const storeScript = `import base64,fcntl,json,os,pathlib,shutil,stat,sys,tempfile
root=pathlib.Path(sys.argv[1]) if sys.argv[1] else pathlib.Path.home()/'.local/share/codex-dock/uploads'
root.mkdir(mode=0o700,parents=True,exist_ok=True)
info=root.lstat()
if not stat.S_ISDIR(info.st_mode) or info.st_uid!=os.getuid(): raise ValueError('unsafe upload directory')
os.chmod(root,0o700)
with os.fdopen(os.open(root/'.lock',os.O_CREAT|os.O_RDWR|os.O_NOFOLLOW,0o600),'r+') as lock:
 fcntl.flock(lock,fcntl.LOCK_EX)
 files=json.load(sys.stdin)
 if not 1<=len(files)<=3: raise ValueError('count')
 decoded=[]
 for f in files:
  name=f['name']
  if not name or name in ('.','..') or '/' in name or chr(92) in name or chr(0) in name: raise ValueError('name')
  decoded.append((name,base64.b64decode(f['data'],validate=True)))
 size=sum(len(data) for _,data in decoded)
 if size>6*1024*1024 or any(not data for _,data in decoded): raise ValueError('size')
 used=sum(p.lstat().st_size for p in root.glob('*/*') if p.is_file() and not p.is_symlink())
 if used+size>256*1024*1024: raise ValueError('quota')
 folder=pathlib.Path(tempfile.mkdtemp(prefix='attachment-',dir=root))
 try:
  paths=[]
  for i,(name,data) in enumerate(decoded):
   target=folder/(str(i+1)+'-'+name)
   with os.fdopen(os.open(target,os.O_CREAT|os.O_EXCL|os.O_WRONLY|os.O_NOFOLLOW,0o600),'wb') as out: out.write(data)
   paths.append(str(target))
  print(json.dumps(paths))
 except BaseException:
  shutil.rmtree(folder)
  raise
`
