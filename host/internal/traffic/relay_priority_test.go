package traffic

import (
	"context"
	"testing"
	"time"
)

func TestRelayBackgroundCapDoesNotHoldGameOrDailyProfile(t *testing.T) {
	m := manager(t, Settings{Mode: Gaming, Focus: &FocusSettings{
		Enabled: true, Processes: []FocusProcess{{42, 1234}}, BackgroundMbps: .25,
	}})
	game := ownerKey{Protocol: 17, Local: [4]byte{10, 0, 0, 1}, LocalPort: 1234}
	bulk := ownerKey{Protocol: 6, Local: [4]byte{10, 0, 0, 1}, Remote: [4]byte{192, 0, 2, 1}, LocalPort: 2345, RemotePort: 443}
	m.focus.owners.Store(&ownerSnapshot{
		At: time.Now(), Generation: m.focus.lease.Load().Generation,
		Games: map[uint32]bool{42: true}, Owners: map[ownerKey]uint32{game: 42, bulk: 43},
	})
	ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
	defer cancel()
	f := m.flow(ctx, Bulk, bulk)
	g := m.flow(ctx, Bulk, game)
	defer f.Close()
	defer g.Close()
	if !f.Paced(true) || f.currentClass(Bulk) != Background || g.currentClass(Interactive) != Game {
		t.Fatal("verified owners failed to reach the relay-side scheduler")
	}
	if err := f.Wait(true, 65536); err != nil {
		t.Fatal(err)
	}
	bulkDone := make(chan error, 1)
	go func() { bulkDone <- f.Wait(true, 1200) }()
	if err := g.Datagram(true, 64); err != nil {
		t.Fatal(err)
	}
	select {
	case <-bulkDone:
		t.Fatal("game waited behind background or the background cap was bypassed")
	default:
	}
	s := m.Settings()
	s.Mode = Daily
	if err := m.Configure(s); err != nil {
		t.Fatal(err)
	}
	select {
	case err := <-bulkDone:
		if err != nil || f.Paced(true) || g.currentClass(Bulk) != Bulk {
			t.Fatal("daily profile retained game restrictions", err)
		}
	case <-time.After(time.Second):
		t.Fatal("switching to daily kept the old pacing deadline")
	}
}
