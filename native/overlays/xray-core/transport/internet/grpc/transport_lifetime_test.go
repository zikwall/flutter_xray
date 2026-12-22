package grpc

import (
	"github.com/xtls/xray-core/common/net"
	"github.com/xtls/xray-core/transport/internet"
	"google.golang.org/grpc/connectivity"
	"testing"
)

func TestTransportLifetimeGRPC(t *testing.T) {
	dest := net.TCPDestination(net.LocalHostIP, 0)
	cfg := &internet.MemoryStreamConfig{ProtocolSettings: &Config{}, Lifetime: new(internet.TransportLifetime)}
	conn, err := getGrpcClient(t.Context(), dest, cfg)
	if err != nil {
		t.Fatal(err)
	}
	cfg.Lifetime.Close()
	if conn.GetState() != connectivity.Shutdown {
		t.Fatal("gRPC still active")
	}
	if _, err := getGrpcClient(t.Context(), dest, cfg); err == nil {
		t.Fatal("gRPC reopened after shutdown")
	}
	globalDialerAccess.Lock()
	defer globalDialerAccess.Unlock()
	if _, ok := globalDialerMap[dialerConf{dest, cfg}]; ok {
		t.Fatal("gRPC cache retained the outbound")
	}
}
