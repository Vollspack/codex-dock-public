package codex

import (
	"codexdock/internal/childprocess"
	"context"
	"encoding/json"
	"errors"
	"github.com/gorilla/websocket"
	"io"
	"net"
	"os/exec"
	"strings"
	"sync"
	"sync/atomic"
	"time"
)

// ErrThreadUnavailable identifies metadata without a resumable rollout.
var ErrMethodUnsupported = errors.New("Codex method unsupported")

var ErrThreadUnavailable = errors.New("thread has no stored rollout")

type Event struct {
	ID     json.RawMessage `json:"id,omitempty"`
	Method string          `json:"method,omitempty"`
	Params json.RawMessage `json:"params,omitempty"`
	Result json.RawMessage `json:"result,omitempty"`
	Error  json.RawMessage `json:"error,omitempty"`
}
type Client struct {
	ws      *websocket.Conn
	write   sync.Mutex
	mu      sync.Mutex
	pending map[int64]chan Event
	Events  chan Event
	done    chan struct{}
	once    sync.Once
	seq     atomic.Int64
	cleanup func()
}

func Connect(ctx context.Context, args []string) (*Client, error) {
	if len(args) == 0 {
		return nil, errors.New("missing Codex command")
	}
	cmd := exec.Command(args[0], args[1:]...)
	childprocess.IsolateConsole(cmd)
	in, e := cmd.StdinPipe()
	if e != nil {
		return nil, e
	}
	out, e := cmd.StdoutPipe()
	if e != nil {
		return nil, e
	}
	cmd.Stderr = io.Discard
	if e = cmd.Start(); e != nil {
		return nil, e
	}
	a, b := net.Pipe()
	cleanup := func() {
		a.Close()
		b.Close()
		in.Close()
		out.Close()
		if cmd.Process != nil {
			cmd.Process.Kill()
		}
	}
	go func() { io.Copy(in, b); in.Close() }()
	go func() { io.Copy(b, out); b.Close() }()
	go cmd.Wait()
	d := websocket.Dialer{HandshakeTimeout: 10 * time.Second, NetDialContext: func(context.Context, string, string) (net.Conn, error) { return a, nil }}
	ws, _, e := d.DialContext(ctx, "ws://localhost/", nil)
	if e != nil {
		cleanup()
		return nil, e
	}
	ws.SetReadLimit(8 << 20)
	c := &Client{ws: ws, pending: map[int64]chan Event{}, Events: make(chan Event, 128), done: make(chan struct{}), cleanup: cleanup}
	go c.read()
	_, e = c.Call(ctx, "initialize", map[string]any{"clientInfo": map[string]string{"name": "codex_dock", "version": "0.1.0"}, "capabilities": map[string]bool{"experimentalApi": true}})
	if e != nil {
		c.Close()
		return nil, e
	}
	if e = c.send(map[string]any{"method": "initialized", "params": map[string]any{}}); e != nil {
		c.Close()
		return nil, e
	}
	return c, nil
}
func (c *Client) send(v any) error {
	c.write.Lock()
	defer c.write.Unlock()
	c.ws.SetWriteDeadline(time.Now().Add(10 * time.Second))
	return c.ws.WriteJSON(v)
}
func (c *Client) read() {
	defer c.Close()
	for {
		var v Event
		if e := c.ws.ReadJSON(&v); e != nil {
			return
		}
		if len(v.ID) > 0 && v.Method == "" {
			var id int64
			if json.Unmarshal(v.ID, &id) == nil {
				c.mu.Lock()
				ch := c.pending[id]
				c.mu.Unlock()
				if ch != nil {
					select {
					case ch <- v:
					default:
					}
				}
			}
		} else {
			select {
			case c.Events <- v:
			case <-c.done:
				return
			default:
				return
			}
		}
	}
}
func (c *Client) Call(ctx context.Context, method string, params any) (json.RawMessage, error) {
	id := c.seq.Add(1)
	ch := make(chan Event, 1)
	c.mu.Lock()
	c.pending[id] = ch
	c.mu.Unlock()
	defer func() { c.mu.Lock(); delete(c.pending, id); c.mu.Unlock() }()
	if e := c.send(map[string]any{"id": id, "method": method, "params": params}); e != nil {
		return nil, e
	}
	select {
	case v := <-ch:
		if len(v.Error) > 0 {
			var failure struct {
				Code    int    `json:"code"`
				Message string `json:"message"`
			}
			if json.Unmarshal(v.Error, &failure) == nil && failure.Code == -32600 && strings.HasPrefix(failure.Message, "no rollout found for thread id ") {
				return nil, ErrThreadUnavailable
			}
			if failure.Code == -32601 {
				return nil, ErrMethodUnsupported
			}
			return nil, errors.New("Codex rejected request")
		}
		return v.Result, nil
	case <-ctx.Done():
		return nil, ctx.Err()
	case <-c.done:
		return nil, errors.New("Codex disconnected")
	}
}
func (c *Client) Reply(id json.RawMessage, result any) error {
	return c.send(map[string]any{"id": id, "result": result})
}
func (c *Client) Close()                { c.once.Do(func() { close(c.done); c.ws.Close(); c.cleanup() }) }
func (c *Client) Done() <-chan struct{} { return c.done }

func (c *Client) EventsChan() <-chan Event { return c.Events }
