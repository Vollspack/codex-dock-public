package dock

import (
	"context"
	"github.com/gorilla/websocket"
	"time"
)

const maxDeviceConnections = 12
const maxTotalConnections = 16
const connectionTimeout = 90 * time.Second

type connectionHealth struct {
	seen   time.Time
	cancel context.CancelFunc
}

// Caller holds mu. A quiet but responsive connection is not unused: background
// approvals and Android Auto must remain connected even without chat messages.
func (s *Server) expireConnectionsLocked(now time.Time) {
	for ws, h := range s.health {
		if now.Sub(h.seen) < connectionTimeout {
			continue
		}
		delete(s.health, ws)
		delete(s.connections, ws)
		h.cancel()
		ws.Close()
	}
}
func (s *Server) connectionRoomLocked(device string) bool {
	if len(s.connections) >= maxTotalConnections {
		return false
	}
	count := 0
	for _, d := range s.connections {
		if d == device {
			count++
		}
	}
	return count < maxDeviceConnections
}
func (s *Server) touchConnection(ws *websocket.Conn) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if h, ok := s.health[ws]; ok {
		h.seen = time.Now()
		s.health[ws] = h
	}
}
