package internet

import (
	"net"
	"sync"
)

// TransportLifetime belongs to one outbound, including its download transport.
// Closing an individual stream must not interrupt other streams on the same TCP connection.
type TransportLifetime struct {
	mu      sync.Mutex
	closed  bool
	release []func()
	sockets map[*transportConn]struct{}
}

func (l *TransportLifetime) Closed() bool {
	if l == nil {
		return false
	}
	l.mu.Lock()
	defer l.mu.Unlock()
	return l.closed
}

// OnClose registers a pool eviction. False means shutdown won the race and
// the caller must discard its new client instead of publishing it.
func (l *TransportLifetime) OnClose(release func()) bool {
	if l == nil {
		return true
	}
	l.mu.Lock()
	defer l.mu.Unlock()
	if l.closed {
		return false
	}
	l.release = append(l.release, release)
	return true
}

// TrackConn includes active SplitHTTP streams, which CloseIdleConnections skips.
func (l *TransportLifetime) TrackConn(c net.Conn) (net.Conn, error) {
	if l == nil {
		return c, nil
	}
	l.mu.Lock()
	if l.closed {
		l.mu.Unlock()
		c.Close()
		return nil, net.ErrClosed
	}
	if l.sockets == nil {
		l.sockets = make(map[*transportConn]struct{})
	}
	tracked := &transportConn{Conn: c, owner: l}
	l.sockets[tracked] = struct{}{}
	l.mu.Unlock()
	return tracked, nil
}

type transportConn struct {
	net.Conn
	owner *TransportLifetime
}

func (c *transportConn) Close() error {
	c.owner.mu.Lock()
	delete(c.owner.sockets, c)
	c.owner.mu.Unlock()
	return c.Conn.Close()
}

func (l *TransportLifetime) Close() {
	if l == nil {
		return
	}
	l.mu.Lock()
	l.closed = true
	release, sockets := l.release, l.sockets
	l.release, l.sockets = nil, nil
	l.mu.Unlock()

	// Both pool eviction and Conn.Close may re-enter transport code.
	for _, fn := range release {
		fn()
	}
	for c := range sockets {
		c.Close()
	}
}
