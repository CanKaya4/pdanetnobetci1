package traffic

import (
	"sync"
	"time"
)

// Sparse UDP gets low-latency service even when Windows cannot identify an app
// behind hotspot NAT. A bounded credit prevents a small-packet bulk transfer
// from receiving permanent real-time priority. Payloads are never inspected.
type datagramPriority struct {
	mu      sync.Mutex
	buckets [2]datagramCredit
}

type datagramCredit struct {
	at     time.Time
	tokens float64
}

func (p *datagramPriority) class(now time.Time, down bool, size int, base Class) Class {
	if (base != Bulk && base != Shared) || size < 0 || size > 1200 {
		return base
	}
	p.mu.Lock()
	defer p.mu.Unlock()
	i := 0
	if down {
		i = 1
	}
	b := &p.buckets[i]
	if b.at.IsZero() {
		b.tokens = 4800
	} else if now.Before(b.at) {
		return base
	} else {
		b.tokens = min(4800, b.tokens+now.Sub(b.at).Seconds()*32768)
	}
	b.at = now
	cost := float64(max(1, size))
	if b.tokens < cost {
		return base
	}
	b.tokens -= cost
	return Interactive
}
