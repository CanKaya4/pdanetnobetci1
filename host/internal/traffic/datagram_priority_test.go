package traffic

import (
	"context"
	"testing"
	"time"
)

func TestHotspotRealtimePriorityIsBoundedAndDirectional(t *testing.T) {
	var p datagramPriority
	now := time.Now()
	for range 4 {
		if p.class(now, true, 1200, Shared) != Interactive {
			t.Fatal("hotspot game/voice datagram kept bulk shared priority")
		}
	}
	if p.class(now, true, 1200, Shared) != Shared {
		t.Fatal("bulk small-packet transfer received unbounded real-time priority")
	}
	if p.class(now, false, 1200, Shared) != Interactive || p.class(now.Add(time.Second), true, 1200, Shared) != Interactive {
		t.Fatal("independent directions or refill failed")
	}
	if p.class(now, false, 1400, Shared) != Shared || p.class(now, false, 1200, Background) != Background {
		t.Fatal("large datagram or explicit background owner was promoted")
	}
	for _, mode := range []Mode{Daily, Streaming, Gaming} {
		if weight(mode, Interactive) <= weight(mode, Shared) || weight(mode, Bulk) <= 0 {
			t.Fatal("streaming can overtake sparse real-time traffic or starve bulk", mode)
		}
	}
}

func TestSharedRealtimeDatagramOvertakesQueuedDownload(t *testing.T) {
	m := manager(t, Settings{Mode: Auto, DownloadMbps: .08})
	seed := m.Flow(context.Background(), Bulk)
	defer seed.Close()
	if err := seed.Wait(true, 2000); err != nil {
		t.Fatal(err)
	}
	bulk := m.Flow(context.Background(), Bulk)
	defer bulk.Close()
	shared := m.Flow(context.Background(), Shared)
	defer shared.Close()
	order := make(chan string, 2)
	go func() {
		if bulk.Wait(true, 1200) == nil {
			order <- "bulk"
		}
	}()
	deadline := time.Now().Add(time.Second)
	for m.down.pending.Load() == 0 && time.Now().Before(deadline) {
		time.Sleep(time.Millisecond)
	}
	go func() {
		if shared.Datagram(true, 1200) == nil {
			order <- "realtime"
		}
	}()
	for _, want := range []string{"realtime", "bulk"} {
		select {
		case got := <-order:
			if got != want {
				t.Fatalf("got %s, want %s", got, want)
			}
		case <-time.After(2 * time.Second):
			t.Fatal("shared realtime traffic or bulk download starved")
		}
	}
}
