package dock

import (
	"context"
	"github.com/gorilla/websocket"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func TestConnectionCapacity(t *testing.T) {
	s := NewServer(identity(t), nil)
	for n := 0; n < 12; n++ {
		if !s.connectionRoomLocked("one") {
			t.Fatal("capacity below twelve")
		}
		s.connections[&websocket.Conn{}] = "one"
	}
	if s.connectionRoomLocked("one") {
		t.Fatal("device cap exceeded")
	}
	if !s.connectionRoomLocked("two") {
		t.Fatal("other device blocked")
	}
	for n := 0; n < 4; n++ {
		s.connections[&websocket.Conn{}] = "two"
	}
	if s.connectionRoomLocked("three") {
		t.Fatal("global cap exceeded")
	}
}
func TestStaleConnectionReclaimedWithoutClosingHealthyIdle(t *testing.T) {
	pairs := make(chan *websocket.Conn, 2)
	ts := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		ws, e := (&websocket.Upgrader{}).Upgrade(w, r, nil)
		if e == nil {
			pairs <- ws
		}
	}))
	defer ts.Close()
	s := NewServer(identity(t), nil)
	connect := func() (*websocket.Conn, *websocket.Conn) {
		c, _, e := websocket.DefaultDialer.Dial("ws"+strings.TrimPrefix(ts.URL, "http"), nil)
		if e != nil {
			t.Fatal(e)
		}
		t.Cleanup(func() { c.Close() })
		return c, <-pairs
	}
	deadClient, dead := connect()
	_, healthy := connect()
	defer healthy.Close()
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	now := time.Now()
	s.connections[dead] = "one"
	s.health[dead] = connectionHealth{now.Add(-connectionTimeout - time.Second), cancel}
	s.connections[healthy] = "one"
	s.health[healthy] = connectionHealth{now.Add(-connectionTimeout - time.Second), func() { t.Error("healthy cancelled") }}
	s.touchConnection(healthy) // A pong keeps a quiet background connection alive.
	s.mu.Lock()
	s.expireConnectionsLocked(now)
	s.mu.Unlock()
	if len(s.connections) != 1 || s.connections[healthy] != "one" {
		t.Fatal("incorrect eviction")
	}
	select {
	case <-ctx.Done():
	default:
		t.Fatal("backend work not cancelled")
	}
	deadClient.SetReadDeadline(time.Now().Add(time.Second))
	if _, _, e := deadClient.ReadMessage(); e == nil {
		t.Fatal("dead socket not closed")
	}
	s.mu.Lock()
	s.expireConnectionsLocked(now)
	s.mu.Unlock() // Cleanup remains idempotent.
}
