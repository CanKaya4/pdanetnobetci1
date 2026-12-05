package bridge

import (
	"encoding/json"
	"math"
	"testing"
	"time"
)

func TestSocketPressureNeedsRecognizedFiniteTelemetry(t *testing.T) {
	good := RemoteStatus{PhoneUploadMetric: "tcp-socket-acceptance", PhoneUploadWindowMs: 4000, PhoneUploadSocketPendingBytes: 16384, PhoneUploadBlockedMs: 125.5}
	if b, d := good.RelayUploadPressure(); b != 16384 || d != 125500*time.Microsecond {
		t.Fatal(b, d)
	}
	for _, change := range []func(*RemoteStatus){
		func(s *RemoteStatus) { s.PhoneUploadMetric = "" },
		func(s *RemoteStatus) { s.PhoneUploadWindowMs = 0 },
		func(s *RemoteStatus) { s.PhoneUploadSocketPendingBytes = 1 << 31 },
		func(s *RemoteStatus) { s.PhoneUploadBlockedMs = math.NaN() },
		func(s *RemoteStatus) { s.PhoneUploadBlockedMs = math.Inf(1) },
		func(s *RemoteStatus) { s.PhoneUploadBlockedMs = -1 },
	} {
		s := good
		change(&s)
		if b, d := s.RelayUploadPressure(); b != 0 || d != 0 {
			t.Fatal("invalid evidence accepted", b, d)
		}
	}
	good.PhoneUploadBlockedMs = 120000
	if _, d := good.RelayUploadPressure(); d != 30*time.Second {
		t.Fatal("stall was not bounded", d)
	}
	var legacy RemoteStatus
	if err := json.Unmarshal([]byte(`{"network":"CELLULAR Network 176 / rmnet0","mode":"auto"}`), &legacy); err != nil {
		t.Fatal(err)
	}
	if b, d := legacy.RelayUploadPressure(); b != 0 || d != 0 {
		t.Fatal("legacy status invented pressure")
	}
}

func TestCellularIdentityExcludesTransientDnsError(t *testing.T) {
	s := RemoteStatus{Network: "CELLULAR Network 176 / rmnet0 · DNS-over-HTTPS hatası: SocketTimeoutException"}
	if s.CellularIdentity() != "CELLULAR Network 176 / rmnet0" {
		t.Fatal(s.CellularIdentity())
	}
	s.NetworkIdentity = "CELLULAR Network 177 / rmnet0"
	if s.CellularIdentity() != s.NetworkIdentity {
		t.Fatal("explicit identity ignored")
	}
	if (RemoteStatus{Network: "UNAVAILABLE"}).CellularIdentity() != "UNAVAILABLE" {
		t.Fatal("outage disguised")
	}
}
