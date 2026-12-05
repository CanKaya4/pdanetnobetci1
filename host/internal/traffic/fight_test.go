package traffic

import (
	"context"
	"encoding/binary"
	"testing"
	"time"
)

func TestLargeFightBurstRetainsProcessPriorityAmidBulk(t *testing.T) {
	m, o := focusFixture(t)
	settings := m.Settings()
	settings.UploadMbps = 4
	if err := m.Configure(settings); err != nil {
		t.Fatal(err)
	}
	game := packet(1, 7000, 1400)
	ownPacket(o, game, 42)
	bulk := packet(1, 7001, 1500)
	ownPacket(o, bulk, 43)
	q := m.PacketQueue(false)
	for range 200 {
		q.Enqueue(bulk)
	}
	// 33.6 KiB of large game datagrams is a burst below one CoDel interval
	// at this 4 Mbps test rate. Longer queues should still discard stale data.
	for range 24 {
		q.Enqueue(game)
	}
	ctx, cancel := context.WithTimeout(context.Background(), time.Second)
	defer cancel()
	start := time.Now()
	games := 0
	bulkSent := 0
	for games < 24 {
		p, err := q.Read(ctx)
		if err != nil {
			t.Fatal("fight packets did not progress", err)
		}
		if binary.BigEndian.Uint16(p[20:22]) == 7000 {
			games++
		} else {
			bulkSent++
		}
	}
	if bulkSent >= 80 || time.Since(start) > 700*time.Millisecond {
		t.Fatal("verified large game packets were demoted or held behind bulk", bulkSent, time.Since(start))
	}
	if s := m.Snapshot(); s.GamePackets != 24 || s.CoDelDrops != 0 {
		t.Fatal("transient fight burst was dropped or not prioritized", s)
	}
}
