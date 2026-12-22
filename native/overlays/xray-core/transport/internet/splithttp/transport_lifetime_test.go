package splithttp

import (
	"github.com/xtls/xray-core/common/net"
	"github.com/xtls/xray-core/transport/internet"
	"testing"
)

func TestTransportLifetimeSplitHTTPIsolation(t *testing.T) {
	dest := net.TCPDestination(net.LocalHostIP, 443)
	config := func() *internet.MemoryStreamConfig {
		return &internet.MemoryStreamConfig{ProtocolSettings: &Config{}, Lifetime: new(internet.TransportLifetime)}
	}
	first, second := config(), config()
	defer second.Lifetime.Close()
	a, _ := getHTTPClient(t.Context(), dest, first)
	b, _ := getHTTPClient(t.Context(), dest, second)
	if a == nil || b == nil || a == b {
		t.Fatal("outbounds must own distinct clients")
	}
	first.Lifetime.Close()
	if c, _ := getHTTPClient(t.Context(), dest, first); c != nil {
		t.Fatal("stale upload reopened the closed pool")
	}
	if c, _ := getHTTPClient(t.Context(), dest, second); c != b {
		t.Fatal("shutdown interrupted another outbound")
	}
	globalDialerAccess.Lock()
	defer globalDialerAccess.Unlock()
	if _, ok := globalDialerMap[dialerConf{dest, first}]; ok {
		t.Fatal("SplitHTTP cache retained the outbound")
	}
}
