package traffic

import (
	"context"
	"errors"
	"sync"
	"sync/atomic"
	"time"
)

type request struct {
	ctx    context.Context
	id     uint64
	class  Class
	cost   int
	at     time.Time
	done   chan error
	finish float64
}
type scheduler struct {
	m          *Manager
	down       bool
	requests   chan *request
	releases   chan uint64
	changed    chan struct{}
	stop, done chan struct{}
	once       sync.Once
	pending    atomic.Int64
}

func newScheduler(m *Manager, down bool) *scheduler {
	s := &scheduler{m: m, down: down, requests: make(chan *request, 256), releases: make(chan uint64, 256), changed: make(chan struct{}, 1), stop: make(chan struct{}), done: make(chan struct{})}
	go s.run()
	return s
}
func (s *scheduler) wake() {
	select {
	case s.changed <- struct{}{}:
	default:
	}
}
func (s *scheduler) close() { s.once.Do(func() { close(s.stop) }); <-s.done }
func (s *scheduler) wait(ctx context.Context, id uint64, class Class, cost int) error {
	if cost < 1 || cost > 65537 {
		return errors.New("invalid scheduling cost")
	}
	r := &request{ctx: ctx, id: id, class: class, cost: cost, at: time.Now(), done: make(chan error, 1)}
	select {
	case s.requests <- r:
	case <-ctx.Done():
		return ctx.Err()
	case <-s.stop:
		return errors.New("scheduler closed")
	}
	select {
	case err := <-r.done:
		return err
	case <-ctx.Done():
		s.wake()
		return ctx.Err()
	case <-s.stop:
		return errors.New("scheduler closed")
	}
}

// Weighted fair byte service: finish times retain per-flow credits while a flow
// lives. No network write runs inside the dispatcher; a blocked bulk socket
// cannot block unrelated UDP sockets. Pacing permits at most one chunk burst.
func (s *scheduler) run() {
	defer close(s.done)
	queue := []*request{}
	last := map[uint64]float64{}
	virtual := 0.0
	due := time.Now()
	var grantedAt time.Time
	grantedCost := 0
	var backgroundGrantedAt time.Time
	backgroundGrantedCost := 0
	timer := time.NewTimer(time.Hour)
	defer timer.Stop()
	add := func(r *request) {
		if r.ctx.Err() != nil {
			r.done <- r.ctx.Err()
			return
		}
		if len(queue) >= 512 {
			s.m.rejectedRequest()
			r.done <- errors.New("scheduler queue full")
			return
		}
		_, w, _ := s.m.policy(s.down, r.class)
		r.finish = max(last[r.id], virtual) + float64(r.cost)/w
		last[r.id] = r.finish
		queue = append(queue, r)
		s.pending.Add(1)
	}
	defer func() {
		for _, r := range queue {
			r.done <- errors.New("scheduler closed")
		}
		s.pending.Store(0)
	}()
	for {
		select {
		case <-s.stop:
			return
		default:
		}
		select {
		case id := <-s.releases:
			delete(last, id)
		default:
		}
		// Admit a bounded batch before selection, so competing flows are visible.
		for i := 0; i < 256; i++ {
			select {
			case r := <-s.requests:
				add(r)
			default:
				i = 256
			}
		}
		kept := queue[:0]
		for _, r := range queue {
			if r.ctx.Err() != nil {
				r.done <- r.ctx.Err()
				s.pending.Add(-1)
			} else {
				kept = append(kept, r)
			}
		}
		queue = kept
		wait := time.Hour
		if len(queue) > 0 {
			now := time.Now()
			bgRate := 0.0
			if s.down {
				bgRate = s.m.backgroundRate(true)
			}
			bgDue := due
			if bgRate > 0 {
				bgDue = maxTime(due, backgroundGrantedAt.Add(pacingDelay(backgroundGrantedCost, bgRate)))
			}
			best := -1
			for i, r := range queue {
				eligible := due
				if r.class == Background {
					eligible = bgDue
				}
				if now.Before(eligible) {
					wait = min(wait, eligible.Sub(now))
					continue
				}
				if best == -1 || r.finish < queue[best].finish {
					best = i
				}
			}
			if best >= 0 {
				r := queue[best]
				queue = append(queue[:best], queue[best+1:]...)
				s.pending.Add(-1)
				virtual = max(virtual, r.finish)
				rate, _, _ := s.m.policy(s.down, r.class)
				grantedAt, grantedCost = now, r.cost
				due = now.Add(pacingDelay(r.cost, rate))
				if r.class == Background && bgRate > 0 {
					backgroundGrantedAt, backgroundGrantedCost = now, r.cost
				}
				s.m.recordWait(time.Since(r.at))
				r.done <- nil
				continue
			}
		}
		timer.Reset(wait)
		select {
		case <-s.stop:
			return
		case r := <-s.requests:
			add(r)
		case id := <-s.releases:
			delete(last, id)
		case <-s.changed:
			// Reprice the outstanding grant when a live ceiling changes. Keeping
			// the old deadline could stall an unlimited profile for minutes.
			rate, _, _ := s.m.policy(s.down, Bulk)
			due = time.Now()
			if rate > 0 && !grantedAt.IsZero() {
				due = grantedAt.Add(time.Duration(float64(grantedCost) * float64(time.Second) / rate))
			}
			// Recompute queued weights after a live profile switch.
			clear(last)
			for _, r := range queue {
				_, w, _ := s.m.policy(s.down, r.class)
				r.finish = max(last[r.id], virtual) + float64(r.cost)/w
				last[r.id] = r.finish
			}
		case <-timer.C:
		}
	}
}

func pacingDelay(bytes int, rate float64) time.Duration {
	if rate <= 0 {
		return 0
	}
	return time.Duration(min(float64(24*time.Hour), float64(bytes)*float64(time.Second)/rate))
}

func maxTime(a, b time.Time) time.Time {
	if a.Before(b) {
		return b
	}
	return a
}

type Flow struct {
	datagrams datagramPriority
	manager   *Manager
	id        uint64
	class     Class
	owner     ownerKey
	ctx       context.Context
	cancel    context.CancelFunc
	once      sync.Once
}

func (m *Manager) Flow(ctx context.Context, class Class) *Flow {
	return m.flow(ctx, class, ownerKey{})
}

// IPv4Flow preserves process priority at the relay-side pacer as well as at
// packet egress. Recheck ownership per grant: a game can start or stop mid-flow.
func (m *Manager) IPv4Flow(ctx context.Context, class Class, protocol byte, local, remote [4]byte, localPort, remotePort uint16) *Flow {
	return m.flow(ctx, class, ownerKey{Protocol: protocol, Local: local, Remote: remote, LocalPort: localPort, RemotePort: remotePort})
}

func (m *Manager) flow(ctx context.Context, class Class, owner ownerKey) *Flow {
	m.mu.Lock()
	m.next++
	id := m.next
	m.active++
	if class == Shared {
		m.shared++
	}
	m.mu.Unlock()
	ctx, cancel := context.WithCancel(ctx)
	return &Flow{manager: m, id: id, class: class, owner: owner, ctx: ctx, cancel: cancel}
}
func (f *Flow) Close() {
	f.once.Do(func() {
		f.cancel()
		m := f.manager
		m.mu.Lock()
		m.active--
		if f.class == Shared {
			m.shared--
		}
		m.mu.Unlock()
		for _, s := range []*scheduler{m.up, m.down} {
			select {
			case s.releases <- f.id:
			case <-s.stop:
			}
		}
	})
}
func (f *Flow) Wait(down bool, size int) error {
	if size == 0 {
		size = 1
	}
	s := f.manager.up
	if down {
		s = f.manager.down
	}
	return s.wait(f.ctx, f.id, f.currentClass(f.class), size)
}
func (f *Flow) Datagram(down bool, size int) error {
	class := f.datagrams.class(time.Now(), down, size, f.class)
	s := f.manager.up
	if down {
		s = f.manager.down
	}
	return s.wait(f.ctx, f.id, f.currentClass(class), max(size, 1))
}

func (f *Flow) currentClass(base Class) Class {
	if f.owner.Protocol != 0 {
		return f.manager.relayClass(f.owner, base)
	}
	return base
}
func (f *Flow) Paced(down bool) bool {
	rate, _, _ := f.manager.policy(down, f.class)
	return rate > 0 || (down && f.currentClass(f.class) == Background && f.manager.backgroundRate(true) > 0)
}

func (f *Flow) chunk(down bool) int {
	rate, _, n := f.manager.policy(down, f.class)
	if down && f.currentClass(f.class) == Background {
		if bg := f.manager.backgroundRate(true); bg > 0 && (rate == 0 || bg < rate) {
			rate = bg
		}
	}
	if down && rate > 0 {
		// Avoid timer-limited downloads while bounding the usual bulk grant
		// to a few milliseconds of airtime ahead of interactive packets.
		return min(16384, max(256, int(rate*.003)))
	}
	return n
}

func (f *Flow) Chunk() int { return f.chunk(false) }
func (f *Flow) Count(down bool, n int) {
	if n > 0 {
		f.manager.addBytes(down, n)
	}
}
