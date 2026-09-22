package dock

import (
	"codexdock/internal/attachments"
	"codexdock/internal/codex"
	"codexdock/internal/workspaces"
	"context"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/sha256"
	"crypto/tls"
	"crypto/x509"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"github.com/gorilla/websocket"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"
)

func identity(t *testing.T) *Identity {
	t.Helper()
	i, e := NewIdentity(nil, nil)
	if e != nil {
		t.Fatal(e)
	}
	return i
}
func request(t *testing.T, i Invitation) (PairRequest, *ecdsa.PrivateKey) {
	t.Helper()
	k, e := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if e != nil {
		t.Fatal(e)
	}
	b, _ := x509.MarshalPKIXPublicKey(&k.PublicKey)
	r := PairRequest{ID: i.ID, Secret: i.Secret, PublicKey: base64.StdEncoding.EncodeToString(b), Name: "Testgerät"}
	h := sha256.Sum256([]byte(Transcript(i.Pin, r)))
	sig, _ := ecdsa.SignASN1(rand.Reader, k, h[:])
	r.Signature = base64.StdEncoding.EncodeToString(sig)
	return r, k
}
func TestPairProofApprovalAndSingleUse(t *testing.T) {
	i := identity(t)
	p := NewPairing(i)
	v := p.Open("https://test")
	r, k := request(t, v)
	bad := r
	bad.Name = "attacker"
	if _, e := p.Request(bad); e == nil {
		t.Fatal("modified transcript accepted")
	}
	a, e := p.Request(r)
	if e != nil || a.State != "pending" {
		t.Fatal(e)
	}
	if len(i.List()) != 0 {
		t.Fatal("registered before local confirmation")
	}
	if p.Approve("wrong") == nil {
		t.Fatal("wrong comparison accepted")
	}
	if e = p.Approve(a.Code); e != nil {
		t.Fatal(e)
	}
	a, e = p.Request(r)
	if e != nil || a.State != "approved" {
		t.Fatal(e)
	}
	cert, e := x509.ParseCertificate(a.Certificate)
	if e != nil || !cert.PublicKey.(*ecdsa.PublicKey).Equal(&k.PublicKey) || !i.Authorized(cert) {
		t.Fatal("invalid registration")
	}
	other, _ := request(t, v)
	if _, e = p.Request(other); e == nil {
		t.Fatal("invitation reused by another key")
	}
	if p.Approve(a.Code) == nil {
		t.Fatal("second registration allowed")
	}
	if len(i.List()) != 1 {
		t.Fatal("duplicate device")
	}
}
func TestExpiryCancellationAndConcurrentClaim(t *testing.T) {
	p := NewPairing(identity(t))
	now := time.Now()
	p.now = func() time.Time { return now }
	v := p.Open("https://test")
	a, _ := request(t, v)
	b, _ := request(t, v)
	var wins atomic.Int32
	var wg sync.WaitGroup
	for _, r := range []PairRequest{a, b} {
		wg.Add(1)
		go func(r PairRequest) {
			defer wg.Done()
			if _, e := p.Request(r); e == nil {
				wins.Add(1)
			}
		}(r)
	}
	wg.Wait()
	if wins.Load() != 1 {
		t.Fatal("non-atomic claim")
	}
	_, code := p.Pending()
	now = now.Add(3 * time.Minute)
	if p.Approve(code) == nil {
		t.Fatal("approved expired invitation")
	}
	if _, e := p.Request(a); e == nil {
		t.Fatal("expired replay")
	}
	p.Cancel()
	if _, e := p.Request(a); e == nil {
		t.Fatal("cancelled replay")
	}
}
func TestStateFailureAndRevocationPersistence(t *testing.T) {
	i := identity(t)
	v := NewPairing(i).Open("https://test")
	_, k := request(t, v)
	d, e := i.Issue(&k.PublicKey, "A")
	if e != nil {
		t.Fatal(e)
	}
	i.persist = func([]byte) error { return context.Canceled }
	if i.Revoke(d.ID) == nil {
		t.Fatal("storage failure ignored")
	}
	if !i.Authorized(mustCert(t, d.Certificate)) {
		t.Fatal("failed write changed memory")
	}
	i.persist = nil
	if i.Revoke(d.ID) != nil {
		t.Fatal("revoke failed")
	}
	data, _ := json.Marshal(i)
	reloaded, e := NewIdentity(data, nil)
	if e != nil || reloaded.Authorized(mustCert(t, d.Certificate)) {
		t.Fatal("revocation lost")
	}
	if _, e = NewIdentity([]byte("broken"), nil); e == nil {
		t.Fatal("corrupt state accepted")
	}
}
func mustCert(t *testing.T, b []byte) *x509.Certificate {
	t.Helper()
	c, e := x509.ParseCertificate(b)
	if e != nil {
		t.Fatal(e)
	}
	return c
}

type fake struct {
	unsubscribes atomic.Int32
	calls        atomic.Int32
	events       chan codex.Event
	done         chan struct{}
	once         sync.Once
}

func (f *fake) Call(_ context.Context, m string, params any) (json.RawMessage, error) {
	f.calls.Add(1)
	if m == "thread/unsubscribe" {
		f.unsubscribes.Add(1)
	}
	if m == "thread/start" {
		return json.RawMessage(`{"thread":{"id":"new-thread","cwd":"/test","status":{"type":"idle"}}}`), nil
	}
	if m == "thread/loaded/list" {
		return json.RawMessage(`{"data":["test-thread"]}`), nil
	}
	if m == "thread/read" || m == "thread/resume" {
		id := params.(map[string]any)["threadId"].(string)
		if id != "test-thread" && id != "saved-thread" {
			return nil, errors.New("missing thread")
		}
		state := "idle"
		if id == "saved-thread" && m == "thread/read" {
			state = "notLoaded"
		}
		raw, _ := json.Marshal(map[string]any{"model": "test-model", "thread": map[string]any{"id": id, "name": "test", "cwd": "/test", "model": "test-model", "status": map[string]string{"type": state}}})
		return raw, nil
	}
	return json.RawMessage(`{}`), nil
}
func (f *fake) Reply(json.RawMessage, any) error { f.calls.Add(1); return nil }
func (f *fake) Close()                           { f.once.Do(func() { close(f.done) }) }
func (f *fake) Done() <-chan struct{}            { return f.done }
func (f *fake) EventsChan() <-chan codex.Event   { return f.events }
func TestTLSGateAllowlistAndLiveRevocation(t *testing.T) {
	i := identity(t)
	f := &fake{events: make(chan codex.Event, 8), done: make(chan struct{})}
	var dialed atomic.Int32
	s := NewServer(i, func(context.Context) (Backend, error) { dialed.Add(1); return f, nil })
	s.Workspaces = func(context.Context, workspaces.Request) (json.RawMessage, error) {
		return json.RawMessage(`{"cwd":"/test"}`), nil
	}
	var stores atomic.Int32
	s.StoreAttachments = func(_ context.Context, files []attachments.File) ([]string, error) {
		stores.Add(1)
		return []string{"/test/upload.txt"}, nil
	}
	ts := httptest.NewUnstartedServer(s.Handler())
	ts.TLS, _ = s.TLSConfig()
	ts.StartTLS()
	defer ts.Close()
	pool := x509.NewCertPool()
	pool.AddCert(mustCert(t, i.Certificate))
	conf := &tls.Config{MinVersion: tls.VersionTLS13, RootCAs: pool, ServerName: "codex-dock"}
	httpClient := &http.Client{Transport: &http.Transport{TLSClientConfig: conf}, Timeout: 2 * time.Second}
	for _, path := range []string{"/v1/channel", "/sessions", "/health", "/", "/pair"} {
		resp, e := httpClient.Get(ts.URL + path)
		if e != nil {
			t.Fatal(e)
		}
		resp.Body.Close()
		if resp.StatusCode != 403 {
			t.Fatalf("unprotected route %s", path)
		}
	}
	if dialed.Load() != 0 {
		t.Fatal("unauthorized request reached Codex")
	}
	bad := conf.Clone()
	bad.MaxVersion = tls.VersionTLS12
	if _, e := (&http.Client{Transport: &http.Transport{TLSClientConfig: bad}, Timeout: time.Second}).Get(ts.URL); e == nil {
		t.Fatal("TLS downgrade")
	}
	inv := s.Pairing.Open(ts.URL)
	req, k := request(t, inv)
	raw, _ := json.Marshal(req)
	resp, e := httpClient.Post(ts.URL+"/pair", "application/json", strings.NewReader(string(raw)))
	if e != nil {
		t.Fatal(e)
	}
	var res PairResult
	json.NewDecoder(resp.Body).Decode(&res)
	resp.Body.Close()
	if res.State != "pending" {
		t.Fatal("pairing unavailable")
	}
	if dialed.Load() != 0 {
		t.Fatal("pair reached Codex")
	}
	if e = s.Pairing.Approve(res.Code); e != nil {
		t.Fatal(e)
	}
	res, _ = s.Pairing.Request(req)
	leaf := mustCert(t, res.Certificate)
	conf = conf.Clone()
	conf.Certificates = []tls.Certificate{{Certificate: [][]byte{res.Certificate}, PrivateKey: k}}
	wd := websocket.Dialer{TLSClientConfig: conf}
	ws, _, e := wd.Dial("wss"+strings.TrimPrefix(ts.URL, "https")+"/v1/channel", nil)
	if e != nil {
		t.Fatal(e)
	}
	defer ws.Close()
	ws.SetReadDeadline(time.Now().Add(3 * time.Second))
	ws.WriteJSON(Command{ID: "request-1", Action: "arbitrary-shell"})
	var result map[string]any
	if e = ws.ReadJSON(&result); e != nil {
		t.Fatal(e)
	}
	if result["error"] == nil || f.calls.Load() != 0 {
		t.Fatal("unknown action forwarded")
	}
	ws.WriteJSON(Command{ID: "request-2", Action: "list"})
	if e = ws.ReadJSON(&result); e != nil || f.calls.Load() != 2 {
		t.Fatal("authenticated list failed", e)
	}
	beforeCreate := f.calls.Load()
	create := Command{ID: "create-once", Action: "create", Cwd: "/test"}
	for n := 0; n < 2; n++ {
		ws.WriteJSON(create)
		result = nil
		if e = ws.ReadJSON(&result); e != nil || result["error"] != nil {
			t.Fatal("create failed", e, result)
		}
	}
	if f.calls.Load() != beforeCreate+2 {
		t.Fatal("creation replayed")
	}
	// Bound session access, reject arbitrary replies, and never replay a write.
	ws.WriteJSON(Command{ID: "request-3", Action: "subscribe", Thread: "test-thread"})
	if e = ws.ReadJSON(&result); e != nil {
		t.Fatal(e)
	}
	subscribedResult := result["result"].(map[string]any)
	if subscribedResult["model"] != "test-model" || subscribedResult["commands"] != true || subscribedResult["thread"] == nil {
		t.Fatal("resume metadata discarded")
	}
	beforeSelectedCreate := f.calls.Load()
	ws.WriteJSON(Command{ID: "create-selected", Action: "create", Cwd: "/test"})
	result = nil
	if e = ws.ReadJSON(&result); e != nil || result["error"] == nil || f.calls.Load() != beforeSelectedCreate {
		t.Fatal("created while selected", e)
	}
	// Unknown slash commands and old-client slash messages never reach the model.
	for n, action := range []string{"command", "send", "steer"} {
		before := f.calls.Load()
		ws.WriteJSON(Command{ID: fmt.Sprintf("slash-unknown-%d", n), Action: action, Thread: "test-thread", Text: "/unavailable", Turn: "turn"})
		result = nil
		if e = ws.ReadJSON(&result); e != nil || result["error"] == nil || f.calls.Load() != before {
			t.Fatal("slash text escaped command gate", e)
		}
	}
	beforeCommand := f.calls.Load()
	rename := Command{ID: "rename-once", Action: "command", Thread: "test-thread", Text: "/rename New name"}
	for n := 0; n < 2; n++ {
		ws.WriteJSON(rename)
		result = nil
		if e = ws.ReadJSON(&result); e != nil || result["error"] != nil {
			t.Fatal("rename failed", e)
		}
	}
	if f.calls.Load() != beforeCommand+2 {
		t.Fatal("command replayed")
	}
	beforeCommand = f.calls.Load()
	ws.WriteJSON(Command{ID: "foreign-command", Action: "command", Thread: "other-thread", Text: "/status"})
	result = nil
	if e = ws.ReadJSON(&result); e != nil || result["error"] == nil || f.calls.Load() != beforeCommand {
		t.Fatal("foreign command forwarded", e)
	}
	// Forward each fragment before completion, with its message identity intact.
	for _, delta := range []string{"Hallo ", "Welt", "!"} {
		params, _ := json.Marshal(map[string]string{"threadId": "test-thread", "itemId": "reply-1", "delta": delta})
		f.events <- codex.Event{Method: "item/agentMessage/delta", Params: params}
		ws.SetReadDeadline(time.Now().Add(2 * time.Second))
		var event struct {
			Event  string `json:"event"`
			Params struct {
				ItemID string `json:"itemId"`
				Delta  string `json:"delta"`
			} `json:"params"`
		}
		if e = ws.ReadJSON(&event); e != nil || event.Event != "item/agentMessage/delta" || event.Params.ItemID != "reply-1" || event.Params.Delta != delta {
			t.Fatalf("stream fragment not delivered intact: %+v, %v", event, e)
		}
	}
	ws.SetReadDeadline(time.Time{})
	before := f.calls.Load()
	ws.WriteJSON(Command{ID: "request-4", Action: "decision", Thread: "test-thread", Request: "made-up", Decision: "accept"})
	if e = ws.ReadJSON(&result); e != nil {
		t.Fatal(e)
	}
	if f.calls.Load() != before {
		t.Fatal("forged approval forwarded")
	}
	command := Command{ID: "request-5", Action: "send", Thread: "test-thread", Text: "fixed test input"}
	ws.WriteJSON(command)
	if e = ws.ReadJSON(&result); e != nil {
		t.Fatal(e)
	}
	after := f.calls.Load()
	if after != before+1 {
		t.Fatal("write not forwarded")
	}
	ws.WriteJSON(command)
	if e = ws.ReadJSON(&result); e != nil {
		t.Fatal(e)
	}
	if f.calls.Load() != after {
		t.Fatal("write replayed")
	}
	command.Text = "changed"
	ws.WriteJSON(command)
	if e = ws.ReadJSON(&result); e != nil {
		t.Fatal(e)
	}
	if f.calls.Load() != after {
		t.Fatal("ID reused for different write")
	}
	ws.WriteJSON(Command{ID: "request-6", Action: "history", Thread: "other-thread"})
	if e = ws.ReadJSON(&result); e != nil {
		t.Fatal(e)
	}
	if f.calls.Load() != after {
		t.Fatal("unselected thread accessed")
	}
	f.events <- codex.Event{Method: "item/agentMessage/delta", Params: json.RawMessage(`{"threadId":"other-thread","delta":"must-not-leak"}`)}
	ws.WriteJSON(Command{ID: "request-7", Action: "list"})
	result = nil
	if e = ws.ReadJSON(&result); e != nil {
		t.Fatal(e)
	}
	if result["id"] != "request-7" {
		t.Fatal("foreign event leaked")
	}
	if f.unsubscribes.Load() != 1 {
		t.Fatal("returning to list retained old subscription")
	}
	// A released session can no longer receive writes through this channel.
	before = f.calls.Load()
	ws.WriteJSON(Command{ID: "released-write", Action: "send", Thread: "test-thread", Text: "must not run"})
	result = nil
	if e = ws.ReadJSON(&result); e != nil || result["error"] == nil || f.calls.Load() != before {
		t.Fatal("released session remained writable", e)
	}
	ws.WriteJSON(Command{ID: "resubscribe-1", Action: "subscribe", Thread: "test-thread"})
	result = nil
	if e = ws.ReadJSON(&result); e != nil || result["error"] != nil {
		t.Fatal("resubscribe failed", e)
	}
	// Attachments are written once and only for the selected session.
	upload := Command{ID: "upload-file-1", Action: "send", Thread: "test-thread", Attachments: []attachments.Upload{{Name: "note.txt", Data: base64.StdEncoding.EncodeToString([]byte(strings.Repeat("x", 100<<10)))}}}
	for n := 0; n < 2; n++ {
		ws.WriteJSON(upload)
		result = nil
		if e = ws.ReadJSON(&result); e != nil || result["error"] != nil {
			t.Fatal("upload failed", e, result)
		}
	}
	if stores.Load() != 1 {
		t.Fatal("upload replay wrote again")
	}
	upload.ID = "upload-other"
	upload.Thread = "other-thread"
	ws.WriteJSON(upload)
	result = nil
	if e = ws.ReadJSON(&result); e != nil || result["error"] == nil || stores.Load() != 1 {
		t.Fatal("foreign thread upload accepted", e)
	}
	// Even a failed switch must release the previous subscription.
	ws.WriteJSON(Command{ID: "switch-missing", Action: "subscribe", Thread: "missing-thread"})
	result = nil
	if e = ws.ReadJSON(&result); e != nil || result["error"] == nil || f.unsubscribes.Load() != 2 {
		t.Fatal("switch retained old session", e)
	}
	// A persisted session absent from loaded/list must still be resumable.
	ws.WriteJSON(Command{ID: "resume-saved", Action: "subscribe", Thread: "saved-thread"})
	result = nil
	if e = ws.ReadJSON(&result); e != nil || result["error"] != nil {
		t.Fatal("saved session rejected", e)
	}
	if result["result"].(map[string]any)["thread"].(map[string]any)["id"] != "saved-thread" {
		t.Fatal("wrong stored session resumed")
	}
	if e = s.Revoke(Fingerprint(leaf.RawSubjectPublicKeyInfo)); e != nil {
		t.Fatal(e)
	}
	if _, _, e = ws.ReadMessage(); e == nil {
		t.Fatal("revoked channel alive")
	}
	if _, _, e = wd.Dial("wss"+strings.TrimPrefix(ts.URL, "https")+"/v1/channel", nil); e == nil {
		t.Fatal("revoked reconnect accepted")
	}
}

func TestPairHTTPBoundsAndNoCodexCalls(t *testing.T) {
	i := identity(t)
	var calls atomic.Int32
	s := NewServer(i, func(context.Context) (Backend, error) { calls.Add(1); return nil, context.Canceled })
	h := s.Handler()
	for _, body := range []string{`{}`, `{"id":"unknown","secret":"secret"}`, `{"unexpected":true}`, strings.Repeat("x", 5000)} {
		r := httptest.NewRequest("POST", "https://test/pair", strings.NewReader(body))
		r.TLS = &tls.ConnectionState{}
		w := httptest.NewRecorder()
		h.ServeHTTP(w, r)
		if w.Code != 403 {
			t.Fatal("invalid pairing accepted")
		}
	}
	r := httptest.NewRequest("GET", "https://test/v1/channel", nil)
	r.TLS = &tls.ConnectionState{}
	r.Header.Set("Origin", "https://attacker.invalid")
	w := httptest.NewRecorder()
	h.ServeHTTP(w, r)
	if w.Code != 403 {
		t.Fatal("origin accepted")
	}
	for n := 0; n < 125; n++ {
		r := httptest.NewRequest("POST", "https://test/pair", strings.NewReader(`{}`))
		r.TLS = &tls.ConnectionState{}
		w := httptest.NewRecorder()
		h.ServeHTTP(w, r)
		if n == 124 && w.Code != 429 {
			t.Fatal("rate limit missing")
		}
	}
	if calls.Load() != 0 {
		t.Fatal("anonymous call reached Codex")
	}
}
