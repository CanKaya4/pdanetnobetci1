package ipengine

import (
	"context"
	"errors"
	"net"
	"strings"
	"testing"
)

type rejectedTransport struct{}

func (rejectedTransport) Validate() error { return nil }
func (rejectedTransport) DialContext(context.Context, byte, string, uint16) (net.Conn, error) {
	return nil, errors.New("phone rejected flow (status 1)")
}

func TestDialFailureDiagnosticsPreserveCountersAndPrivacy(t *testing.T) {
	e := &Engine{cfg: Config{Transport: rejectedTransport{}}, ctx: context.Background(), live: make(map[*flow]struct{})}
	if err := e.dial(&flow{}, 1, "203.0.113.10", 443); err == nil {
		t.Fatal("failed dial accepted")
	}
	if err := e.dial(&flow{}, 2, "192.168.1.1", 53); err == nil {
		t.Fatal("failed UDP dial accepted")
	}
	snapshot := e.Counters()
	if snapshot.Failed != 2 || snapshot.DialFailures["tcp/public/https/relay-rejected"] != 1 || snapshot.DialFailures["udp/local/dns/relay-rejected"] != 1 {
		t.Fatalf("incorrect diagnostic totals: %+v", snapshot)
	}
	snapshot.DialFailures["tcp/public/https/relay-rejected"] = 999
	if e.Counters().DialFailures["tcp/public/https/relay-rejected"] != 1 {
		t.Fatal("snapshot aliases mutable engine state")
	}
	for key := range snapshot.DialFailures {
		if strings.Contains(key, "203.0.113") || strings.Contains(key, "192.168") {
			t.Fatal("destination leaked")
		}
	}
}
