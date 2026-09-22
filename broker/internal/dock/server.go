package dock

import (
	"codexdock/internal/attachments"
	"codexdock/internal/codex"
	"codexdock/internal/workspaces"
	"context"
	"crypto/tls"
	"crypto/x509"
	"encoding/base64"
	"encoding/json"
	"errors"
	"github.com/gorilla/websocket"
	"io"
	"net"
	"net/http"
	"strings"
	"sync"
	"time"
)

type Backend interface {
	Call(context.Context, string, any) (json.RawMessage, error)
	Reply(json.RawMessage, any) error
	Close()
	Done() <-chan struct{}
	EventsChan() <-chan codex.Event
}
type Dial func(context.Context) (Backend, error)
type Server struct {
	Workspaces       workspaces.Manager
	Identity         *Identity
	Pairing          *Pairing
	Dial             Dial
	StoreAttachments attachments.Store
	mu               sync.Mutex
	connections      map[*websocket.Conn]string
	health           map[*websocket.Conn]connectionHealth
	rateStart        time.Time
	rateCount        int
	inflight         chan struct{}
	writes           map[string]cached
}
type cached struct {
	at     time.Time
	hash   string
	result any
}

func NewServer(i *Identity, d Dial) *Server {
	return &Server{Identity: i, Pairing: NewPairing(i), Dial: d, connections: map[*websocket.Conn]string{}, health: map[*websocket.Conn]connectionHealth{}, inflight: make(chan struct{}, 16), writes: map[string]cached{}}
}
func (s *Server) TLSConfig() (*tls.Config, error) {
	cert, e := s.Identity.TLS()
	if e != nil {
		return nil, e
	}
	pool := x509.NewCertPool()
	pool.AddCert(cert.Leaf)
	return &tls.Config{MinVersion: tls.VersionTLS13, Certificates: []tls.Certificate{cert}, ClientAuth: tls.VerifyClientCertIfGiven, ClientCAs: pool, SessionTicketsDisabled: true, VerifyConnection: func(cs tls.ConnectionState) error {
		if len(cs.PeerCertificates) > 0 && !s.Identity.Authorized(cs.PeerCertificates[0]) {
			return errors.New("device denied")
		}
		return nil
	}}, nil
}
func (s *Server) Revoke(id string) error {
	if e := s.Identity.Revoke(id); e != nil {
		return e
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	for c, d := range s.connections {
		if d == id {
			c.Close()
		}
	}
	return nil
}
func (s *Server) Handler() http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Cache-Control", "no-store")
		w.Header().Set("X-Content-Type-Options", "nosniff")
		if r.TLS == nil {
			http.Error(w, "denied", 403)
			return
		}
		if r.URL.RawQuery != "" || r.Header.Get("Origin") != "" {
			http.Error(w, "denied", 403)
			return
		}
		if r.URL.Path == "/pair" && r.Method == "POST" {
			s.pair(w, r)
			return
		}
		if r.URL.Path != "/v1/channel" || r.Method != "GET" || len(r.TLS.PeerCertificates) == 0 || !s.Identity.Authorized(r.TLS.PeerCertificates[0]) {
			http.Error(w, "denied", 403)
			return
		}
		s.channel(w, r)
	})
}
func (s *Server) pair(w http.ResponseWriter, r *http.Request) {
	s.mu.Lock()
	if time.Since(s.rateStart) > time.Minute {
		s.rateStart = time.Now()
		s.rateCount = 0
	}
	s.rateCount++
	allowed := s.rateCount <= 120
	s.mu.Unlock()
	if !allowed {
		http.Error(w, "unavailable", 429)
		return
	}
	select {
	case s.inflight <- struct{}{}:
		defer func() { <-s.inflight }()
	default:
		http.Error(w, "unavailable", 429)
		return
	}
	var req PairRequest
	dec := json.NewDecoder(http.MaxBytesReader(w, r.Body, 4096))
	dec.DisallowUnknownFields()
	if dec.Decode(&req) != nil || dec.Decode(new(any)) != io.EOF {
		http.Error(w, "denied", 403)
		return
	}
	res, e := s.Pairing.Request(req)
	if e != nil {
		http.Error(w, "denied", 403)
		return
	}
	w.Header().Set("Content-Type", "application/json")
	json.NewEncoder(w).Encode(res)
}

type awaiting struct {
	ID        json.RawMessage
	Method    string
	Questions map[string]bool
}

type Command struct {
	WorkspaceMode string               `json:"workspaceMode,omitempty"`
	FolderName    string               `json:"folderName,omitempty"`
	Repository    string               `json:"repository,omitempty"`
	BaseBranch    string               `json:"baseBranch,omitempty"`
	Branch        string               `json:"branch,omitempty"`
	Title         string               `json:"title,omitempty"`
	Cwd           string               `json:"cwd,omitempty"`
	Attachments   []attachments.Upload `json:"attachments,omitempty"`
	ID            string               `json:"id"`
	Action        string               `json:"action"`
	Thread        string               `json:"thread,omitempty"`
	Text          string               `json:"text,omitempty"`
	Cursor        string               `json:"cursor,omitempty"`
	Turn          string               `json:"turn,omitempty"`
	Request       string               `json:"request,omitempty"`
	Decision      string               `json:"decision,omitempty"`
	Answers       map[string]string    `json:"answers,omitempty"`
}

func (s *Server) channel(w http.ResponseWriter, r *http.Request) {
	cert := r.TLS.PeerCertificates[0]
	device := Fingerprint(cert.RawSubjectPublicKeyInfo)
	s.mu.Lock()
	s.expireConnectionsLocked(time.Now())
	if !s.connectionRoomLocked(device) {
		s.mu.Unlock()
		w.Header().Set("Retry-After", "5")
		http.Error(w, "unavailable", 429)
		return
	}
	up := websocket.Upgrader{HandshakeTimeout: 5 * time.Second, CheckOrigin: func(r *http.Request) bool { return r.Header.Get("Origin") == "" }, EnableCompression: false}
	ws, e := up.Upgrade(w, r, nil)
	if e != nil {
		s.mu.Unlock()
		return
	}
	ctx, cancel := context.WithCancel(r.Context())
	defer cancel()
	s.connections[ws] = device
	s.health[ws] = connectionHealth{time.Now(), cancel}
	s.mu.Unlock()
	defer func() { ws.Close(); s.mu.Lock(); delete(s.connections, ws); delete(s.health, ws); s.mu.Unlock() }()
	ws.SetReadLimit(attachments.MaxMessage)
	ws.SetReadDeadline(time.Now().Add(90 * time.Second))
	ws.SetPongHandler(func(string) error {
		s.touchConnection(ws)
		return ws.SetReadDeadline(time.Now().Add(connectionTimeout))
	})
	if !s.Identity.Authorized(cert) {
		return
	}
	connectCtx, cc := context.WithTimeout(ctx, 15*time.Second)
	backend, e := s.Dial(connectCtx)
	cc()
	if e != nil {
		ws.WriteJSON(map[string]string{"error": "Codex ist nicht erreichbar"})
		return
	}
	defer backend.Close()
	var write sync.Mutex
	send := func(v any) error {
		write.Lock()
		defer write.Unlock()
		if !s.Identity.Authorized(cert) {
			return errors.New("revoked")
		}
		ws.SetWriteDeadline(time.Now().Add(10 * time.Second))
		return ws.WriteJSON(v)
	}
	var subMu sync.Mutex
	subscribed := ""
	approvals := map[string]awaiting{}
	go func() {
		defer ws.Close()
		ticker := time.NewTicker(25 * time.Second)
		defer ticker.Stop()
		for {
			select {
			case <-ctx.Done():
				return
			case <-backend.Done():
				return
			case <-ticker.C:
				s.mu.Lock()
				s.expireConnectionsLocked(time.Now())
				s.mu.Unlock()
				if !s.Identity.Authorized(cert) {
					return
				}
				if ws.WriteControl(websocket.PingMessage, nil, time.Now().Add(5*time.Second)) != nil {
					return
				}
			case ev := <-backend.EventsChan():
				requestKey := base64.RawURLEncoding.EncodeToString(ev.ID)
				var p struct {
					ThreadID string `json:"threadId"`
				}
				json.Unmarshal(ev.Params, &p)
				subMu.Lock()
				selected := subscribed
				subMu.Unlock()
				if !forwardNotice(ev.Method, p.ThreadID, selected, len(ev.ID) > 0) {
					continue
				}
				if ev.Method == "serverRequest/resolved" {
					var resolved struct {
						RequestID json.RawMessage `json:"requestId"`
					}
					json.Unmarshal(ev.Params, &resolved)
					requestKey = base64.RawURLEncoding.EncodeToString(resolved.RequestID)
					subMu.Lock()
					delete(approvals, requestKey)
					subMu.Unlock()
				}
				if len(ev.ID) > 0 {
					if ev.Method != "item/commandExecution/requestApproval" && ev.Method != "item/fileChange/requestApproval" && ev.Method != "item/tool/requestUserInput" {
						continue
					}
					key := requestKey
					subMu.Lock()
					if len(approvals) >= 32 {
						subMu.Unlock()
						return
					}
					questions := map[string]bool{}
					if ev.Method == "item/tool/requestUserInput" {
						var request struct {
							Questions []struct {
								ID string `json:"id"`
							} `json:"questions"`
						}
						json.Unmarshal(ev.Params, &request)
						if len(request.Questions) > 10 {
							subMu.Unlock()
							return
						}
						for _, q := range request.Questions {
							questions[q.ID] = true
						}
					}
					approvals[key] = awaiting{ev.ID, ev.Method, questions}
					subMu.Unlock()
				}
				if len(ev.Params) > 512<<10 {
					if send(map[string]any{"event": "refresh", "thread": selected}) != nil {
						return
					}
					continue
				}
				if send(map[string]any{"event": ev.Method, "params": json.RawMessage(ev.Params), "request": requestKey}) != nil {
					return
				}
			}
		}
	}()
	interval := time.Now()
	requests := 0
	for {
		_, b, e := ws.ReadMessage()
		if e != nil {
			return
		}
		s.touchConnection(ws)
		ws.SetReadDeadline(time.Now().Add(connectionTimeout))
		if !s.Identity.Authorized(cert) {
			return
		}
		if time.Since(interval) > time.Minute {
			interval = time.Now()
			requests = 0
		}
		requests++
		if requests > 120 {
			return
		}
		var cmd Command
		dec := json.NewDecoder(strings.NewReader(string(b)))
		dec.DisallowUnknownFields()
		if dec.Decode(&cmd) != nil || dec.Decode(new(any)) != io.EOF || len(cmd.ID) < 8 || len(cmd.ID) > 80 || len(cmd.Text) > 32000 || len(cmd.Thread) > 100 || len(cmd.Cursor) > 2048 || (len(cmd.Attachments) > 0 && cmd.Action != "send" && cmd.Action != "steer") {
			send(map[string]string{"error": "Ungültige Anfrage"})
			continue
		}
		callCtx, stop := context.WithTimeout(ctx, 20*time.Second)
		var result any
		var err error
		call := func(method string, p any) json.RawMessage {
			v, e := backend.Call(callCtx, method, p)
			err = e
			return v
		}
		subMu.Lock()
		selected := subscribed
		subMu.Unlock()
		// Writing operations are deduplicated for the lifetime of this broker, including reconnects.
		writing := cmd.Action == "async_answer" || cmd.Action == "dismiss_async" || cmd.Action == "archive" || cmd.Action == "create" || cmd.Action == "send" || cmd.Action == "interrupt" || cmd.Action == "decision" || cmd.Action == "answer" || cmd.Action == "steer" || cmd.Action == "command"
		cacheKey := device + ":" + cmd.ID
		hash := Fingerprint(b)
		if writing {
			s.mu.Lock()
			old, ok := s.writes[cacheKey]
			if ok {
				if old.hash != hash {
					result = map[string]string{"error": "Anfrage-ID bereits verwendet"}
				} else {
					result = old.result
				}
				s.mu.Unlock()
				stop()
				send(result)
				continue
			}
			if len(s.writes) >= 4096 {
				s.mu.Unlock()
				stop()
				send(map[string]string{"id": cmd.ID, "error": "Aktionslimit erreicht; kein automatischer Wiederholungsversuch"})
				continue
			}
			s.writes[cacheKey] = cached{time.Now(), hash, map[string]string{"id": cmd.ID, "error": "Ergebnis unklar; Verlauf prüfen, nicht automatisch wiederholen"}}
			s.mu.Unlock()
		}
		// Returning to the list or switching threads must release our previous
		// subscription. Otherwise Dock itself keeps closed CLI sessions loaded.
		if selected != "" && (cmd.Action == "list" || cmd.Action == "recent" || (cmd.Action == "subscribe" && cmd.Thread != selected)) {
			_, err = backend.Call(callCtx, "thread/unsubscribe", map[string]any{"threadId": selected})
			if err != nil {
				stop()
				send(map[string]string{"id": cmd.ID, "error": "Session konnte nicht freigegeben werden; Verbindung neu aufbauen"})
				continue
			}
			subMu.Lock()
			subscribed = ""
			approvals = map[string]awaiting{}
			subMu.Unlock()
		}
		switch cmd.Action {
		case "create":
			if selected != "" || cmd.Thread != "" {
				err = errors.New("Neue Sessions bitte aus der Übersicht starten")
				break
			}
			var created ThreadSummary
			created, err = CreateManagedSession(callCtx, backend, s.Workspaces, cmd)
			result = map[string]any{"thread": created}
		case "workspaces", "branches":
			if selected != "" || s.Workspaces == nil {
				err = userError("Ordnerauswahl nur in der Übersicht mit aktuellem Broker verfügbar")
				break
			}
			action := "list"
			if cmd.Action == "branches" {
				action = "branches"
			}
			result, err = s.Workspaces(callCtx, workspaces.Request{Action: action, Repository: cmd.Repository})
			if err != nil {
				err = userError(err.Error())
			}
		case "archive":
			if selected != "" || cmd.Thread == "" {
				err = userError("Archivieren bitte aus der Übersicht")
				break
			}
			result, err = ArchiveSession(callCtx, backend, cmd.Thread)
			if err == nil {
				result = map[string]any{"archived": true, "threadId": cmd.Thread}
			}
		case "list", "recent":
			var page SessionPage
			page, err = ListSessions(callCtx, backend, cmd.Action == "recent", cmd.Cursor)
			page.Workspaces = s.Workspaces != nil
			page.CreateSessions = s.Workspaces != nil
			page.ArchiveSessions = true
			result = page
		case "usage":
			result, err = readUsageNotices(callCtx, backend)
		case "async_answer", "dismiss_async":
			if selected == "" || cmd.Thread != selected {
				err = errors.New("not selected")
				break
			}
			result, err = s.answerAsync(callCtx, backend, cmd)
		case "question_states":
			if selected == "" || cmd.Thread != selected {
				err = errors.New("not selected")
				break
			}
			result = map[string]any{"asyncStates": s.Identity.asyncStates(selected)}
		case "metadata":
			if selected == "" || cmd.Thread != selected {
				err = errors.New("not selected")
				break
			}
			var thread ThreadSummary
			thread, err = readThread(callCtx, backend, selected)
			result = map[string]any{"thread": thread, "asyncStates": s.Identity.asyncStates(selected)}
		case "command":
			if selected == "" || cmd.Thread != selected || len(cmd.Attachments) != 0 {
				err = errors.New("not selected")
				break
			}
			result, err = runCommand(callCtx, backend, cmd)
		case "subscribe":
			if cmd.Thread == "" {
				err = errors.New("missing thread")
				break
			}
			subMu.Lock()
			subscribed = cmd.Thread
			approvals = map[string]awaiting{}
			subMu.Unlock()
			result, err = ResumeSession(callCtx, backend, cmd.Thread)
			if err != nil {
				subMu.Lock()
				subscribed = ""
				subMu.Unlock()
			} else {
				var resumed map[string]json.RawMessage
				raw, _ := json.Marshal(result)
				if json.Unmarshal(raw, &resumed) != nil {
					err = errors.New("invalid resume response")
					break
				}
				// Restrict metadata to fields needed by the app.
				response := map[string]any{"subscribed": true, "attachments": s.StoreAttachments != nil, "commands": true, "settings": true, "savedSessions": true, "brokerVersion": "0.1.15", "createSessions": true, "asyncQuestions": true}
				for _, key := range []string{"model", "reasoningEffort"} {
					if value, ok := resumed[key]; ok {
						response[key] = value
					}
				}
				var t ThreadSummary
				if rawThread, ok := resumed["thread"]; ok && json.Unmarshal(rawThread, &t) == nil {
					response["thread"] = t
				}
				result = response
			}
		case "history":
			if cmd.Thread == "" || cmd.Thread != selected {
				err = errors.New("not selected")
				break
			}
			result, err = s.historyWithQuestions(callCtx, backend, selected, cmd.Cursor)
		case "steer":
			if isSlash(cmd.Text) {
				err = userError("Slash-Kommandos bitte mit App 0.1.13 ausführen; sie werden nicht als Chat gesendet.")
				break
			}
			if selected == "" || cmd.Thread != selected || cmd.Turn == "" || (strings.TrimSpace(cmd.Text) == "" && len(cmd.Attachments) == 0) {
				err = errors.New("invalid steering")
				break
			}
			input, e := attachments.Input(callCtx, cmd.Text, cmd.Attachments, s.StoreAttachments)
			if e != nil {
				err = e
				break
			}
			result = call("turn/steer", map[string]any{"threadId": selected, "expectedTurnId": cmd.Turn, "input": input})
		case "send":
			if isSlash(cmd.Text) {
				err = userError("Slash-Kommandos bitte mit App 0.1.13 ausführen; sie werden nicht als Chat gesendet.")
				break
			}
			if selected == "" || cmd.Thread != selected || (strings.TrimSpace(cmd.Text) == "" && len(cmd.Attachments) == 0) {
				err = errors.New("not selected")
				break
			}
			input, e := attachments.Input(callCtx, cmd.Text, cmd.Attachments, s.StoreAttachments)
			if e != nil {
				err = e
				break
			}
			result = call("turn/start", map[string]any{"threadId": selected, "input": input})
		case "interrupt":
			if selected == "" || cmd.Thread != selected || cmd.Turn == "" {
				err = errors.New("not selected")
				break
			}
			result = call("turn/interrupt", map[string]string{"threadId": selected, "turnId": cmd.Turn})
		case "answer":
			if selected == "" || cmd.Thread != selected || len(cmd.Answers) > 10 {
				err = errors.New("invalid answers")
				break
			}
			subMu.Lock()
			a, ok := approvals[cmd.Request]
			valid := ok && a.Method == "item/tool/requestUserInput" && len(cmd.Answers) == len(a.Questions)
			for id, text := range cmd.Answers {
				if !a.Questions[id] || len(text) > 8000 {
					valid = false
				}
			}
			if valid {
				delete(approvals, cmd.Request)
			}
			subMu.Unlock()
			if !valid {
				err = errors.New("unknown questions")
				break
			}
			answers := map[string]any{}
			for id, text := range cmd.Answers {
				answers[id] = map[string]any{"answers": []string{text}}
			}
			err = backend.Reply(a.ID, map[string]any{"answers": answers})
			result = map[string]bool{"sent": err == nil}
		case "decision":
			if selected == "" || cmd.Thread != selected || (cmd.Decision != "accept" && cmd.Decision != "decline") {
				err = errors.New("denied")
				break
			}
			subMu.Lock()
			id, ok := approvals[cmd.Request]
			if ok && id.Method != "item/tool/requestUserInput" {
				delete(approvals, cmd.Request)
			}
			subMu.Unlock()
			if !ok || id.Method == "item/tool/requestUserInput" {
				err = errors.New("unknown approval")
				break
			}
			err = backend.Reply(id.ID, map[string]string{"decision": cmd.Decision})
			result = map[string]bool{"sent": err == nil}
		default:
			err = errors.New("unknown action")
		}
		stop()
		response := map[string]any{"id": cmd.ID, "result": result}
		if err != nil {
			message := "Anfrage nicht ausgeführt oder Ergebnis unklar. Verbindung und Verlauf prüfen."
			if errors.Is(err, codex.ErrThreadUnavailable) {
				message = "Diese Session hat keinen gespeicherten Verlauf mehr und kann nicht wieder geöffnet werden. Bitte eine andere gespeicherte Session wählen."
			}
			var safe userError
			if errors.As(err, &safe) {
				message = safe.Error()
			}
			response = map[string]any{"id": cmd.ID, "error": message}
		}
		encoded, _ := json.Marshal(response)
		if len(encoded) > 1<<20 {
			response = map[string]any{"id": cmd.ID, "error": "Antwort überschreitet das Größenlimit"}
		}
		if writing {
			s.mu.Lock()
			s.writes[cacheKey] = cached{time.Now(), hash, response}
			s.mu.Unlock()
		}
		if send(response) != nil {
			return
		}
	}
}

// Bound accepted sockets before TLS parsing. The OS backlog is not an application queue.
type LimitedListener struct {
	net.Listener
	slots chan struct{}
}

func Limit(l net.Listener, n int) net.Listener { return &LimitedListener{l, make(chan struct{}, n)} }
func (l *LimitedListener) Accept() (net.Conn, error) {
	for {
		c, e := l.Listener.Accept()
		if e != nil {
			return nil, e
		}
		select {
		case l.slots <- struct{}{}:
			return &limitedConn{Conn: c, release: func() { <-l.slots }}, nil
		default:
			c.Close()
		}
	}
}

type limitedConn struct {
	net.Conn
	once    sync.Once
	release func()
}

func (c *limitedConn) Close() error { e := c.Conn.Close(); c.once.Do(c.release); return e }
