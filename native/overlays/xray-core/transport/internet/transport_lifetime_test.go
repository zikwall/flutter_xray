package internet

import (
	"errors"
	"io"
	"net"
	"sync"
	"testing"
	"time"
)

func TestTransportLifetimeConcurrentStop(t *testing.T) {
	for range 100 {
		var lifetime TransportLifetime
		local, peer := net.Pipe()
		var group sync.WaitGroup
		group.Go(func() {
			if _, err := lifetime.TrackConn(local); err != nil && !errors.Is(err, net.ErrClosed) {
				t.Error(err)
			}
		})
		group.Go(lifetime.Close)
		group.Wait()
		peer.SetReadDeadline(time.Now().Add(time.Second))
		if _, err := peer.Read(make([]byte, 1)); err != io.EOF {
			t.Fatalf("peer did not observe close: %v", err)
		}
		peer.Close()
		if lifetime.OnClose(func() {}) {
			t.Fatal("closed lifetime accepted a new pool")
		}
	}
}

func TestTransportLifetimeForgetsClosedSockets(t *testing.T) {
	var lifetime TransportLifetime
	local, peer := net.Pipe()
	defer peer.Close()
	tracked, err := lifetime.TrackConn(local)
	if err != nil {
		t.Fatal(err)
	}
	tracked.Close()
	if len(lifetime.sockets) != 0 {
		t.Fatal("closed socket retained")
	}
	calls := 0
	lifetime.OnClose(func() { calls++; lifetime.Closed() })
	lifetime.Close()
	lifetime.Close()
	if calls != 1 {
		t.Fatalf("release called %d times", calls)
	}
}
