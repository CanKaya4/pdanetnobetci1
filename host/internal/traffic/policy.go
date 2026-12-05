// Package traffic provides experimental per-flow byte scheduling and pacing.
// It changes only TetherMax socket delivery, never the OS network configuration.
// Packet queues use CoDel; the mobile base station queue remains outside our control.
package traffic

import (
	"crypto/rand"
	"errors"
	"math"
	"slices"
	"sort"
	"sync"
	"sync/atomic"
	"time"
)

type Mode string

const (
	Auto      Mode = "auto"
	Gaming    Mode = "gaming"
	Streaming Mode = "streaming"
	Daily     Mode = "daily"
	Maximum   Mode = "maximum"
)

type Class uint8

const (
	Bulk Class = iota
	Interactive
	Shared
	Game
	Background
)

type Settings struct {
	DNSProfile   string         `json:"dnsProfile"`
	Mode         Mode           `json:"mode"`
	UploadMbps   float64        `json:"uploadMbps"`
	DownloadMbps float64        `json:"downloadMbps"`
	Adaptive     bool           `json:"adaptive"`
	Focus        *FocusSettings `json:"focus,omitempty"`
}

func (s Settings) Validate() error {
	switch s.DNSProfile {
	case "", "system", "adguard", "family", "cloudflare":
	default:
		return errors.New("invalid DNS profile")
	}
	switch s.Mode {
	case Auto, Gaming, Streaming, Daily, Maximum:
	default:
		return errors.New("invalid traffic mode")
	}
	for _, rate := range []float64{s.UploadMbps, s.DownloadMbps} {
		if math.IsNaN(rate) || math.IsInf(rate, 0) || rate < 0 || rate > 10000 {
			return errors.New("rate ceiling must be 0..10000 Mbps")
		}
	}

	return s.Focus.validate()
}

type Snapshot struct {
	AdaptiveState                          string      `json:"adaptiveState"`
	AdaptiveController                     string      `json:"adaptiveController"`
	SessionID                              string      `json:"sessionId"`
	Sequence                               uint64      `json:"sequence"`
	HostUsage                              []HostUsage `json:"hostUsage,omitempty"`
	OtherHostBytes                         uint64      `json:"otherHostBytes"`
	GameFocusActive                        bool        `json:"gameFocusActive"`
	FocusStatus                            string      `json:"focusStatus"`
	GamePackets, BackgroundPackets         uint64
	AQM                                    string `json:"aqm"`
	VisibleHosts                           int
	CoDelDrops, OverlimitDrops             uint64
	PacketPending                          int64
	Type                                   string   `json:"type"`
	Requested                              Mode     `json:"requested"`
	Active                                 Mode     `json:"active"`
	Settings                               Settings `json:"settings"`
	Games                                  []string `json:"games"`
	Uploaded, Downloaded                   uint64
	UploadMbps, DownloadMbps               float64
	UploadCeilingMbps, DownloadCeilingMbps float64
	QueryRTTMs, JitterMs, ProbeLossPercent *float64
	ProbeSamples                           int
	ProbeMetric                            string   `json:"probeMetric"`
	PathQueueDelayMs                       *float64 `json:"pathQueueDelayMs,omitempty"`
	PathDelayLowerBound                    bool     `json:"pathDelayLowerBound,omitempty"`
	PathMeasurementValid                   bool     `json:"pathMeasurementValid"`
	PathMeasurementAgeMs                   *float64 `json:"pathMeasurementAgeMs,omitempty"`
	PathMeasurementSequence                uint64   `json:"pathMeasurementSequence"`
	RelayUploadPendingBytes                uint64   `json:"relayUploadPendingBytes,omitempty"`
	RelayUploadWriteStallMs                float64  `json:"relayUploadWriteStallMs,omitempty"`
	QueueP50Ms, QueueP95Ms, QueueP99Ms     float64
	ActiveFlows, Pending                   int
	Served, Rejected                       uint64
}
type observation struct {
	at               time.Time
	rtt              time.Duration
	ok               bool
	upMbps, downMbps float64
}
type Manager struct {
	sessionID                  string
	sequence                   uint64
	hostUsage                  map[uint32]*HostUsage
	otherHostBytes             uint64
	focus                      focusRuntime
	visibleHosts               map[uint32]struct{}
	packetQueues               []*PacketQueue
	packetPending              atomic.Int64
	codelDrops, overlimitDrops atomic.Uint64
	mu                         sync.Mutex
	settings                   Settings
	games                      []string
	shared                     int
	upRate, downRate           float64
	// Auto's work/video learning is independent of game-only calibration.
	autoUpRate, autoDownRate float64
	rateGuards               [2][2]rateGuard
	autoUpIdle, autoDownIdle time.Time
	observations             []observation
	lastRTT, jitter          float64
	lastSuccess              time.Time
	highUp, highDown         int
	lowUp, lowDown           int
	measurementEpoch         uint64
	observationMode          Mode
	pathHistory              map[string][]pathObservation
	pathDelay                float64
	pathMeasured             bool
	pathLowerBound           bool
	pathAt                   time.Time
	pathSequence             uint64
	relayPressureAt          time.Time
	relayPendingUploadBytes  uint64
	relayWriteStall          time.Duration
	lastAdjustment           time.Time
	sampleAt                 time.Time
	sampleUp, sampleDown     uint64
	up, down                 *scheduler
	next                     uint64
	active                   int
	upBytes, downBytes       uint64
	lastUp, lastDown         uint64
	lastSnapshot             time.Time
	waits                    [512]float64
	waitCount                int
	served, rejected         uint64
}

func New(s Settings) (*Manager, error) {
	if err := s.Validate(); err != nil {
		return nil, err
	}
	m := &Manager{settings: s, lastSnapshot: time.Now(), sessionID: rand.Text(), hostUsage: make(map[uint32]*HostUsage)}
	m.settings.Focus = cloneFocus(s.Focus)
	m.configureFocus(s.Focus)
	m.resetRates()
	m.up = newScheduler(m, false)
	m.down = newScheduler(m, true)
	return m, nil
}
func (m *Manager) resetRates() {
	m.rateGuards = [2][2]rateGuard{}
	m.upRate = m.settings.UploadMbps
	m.downRate = m.settings.DownloadMbps
	m.autoUpRate, m.autoDownRate = m.upRate, m.downRate
	m.autoUpIdle, m.autoDownIdle = time.Time{}, time.Time{}
	m.highUp, m.highDown = 0, 0
	m.lowUp, m.lowDown = 0, 0
	m.measurementEpoch++
	m.lastAdjustment = time.Time{}
	m.sampleAt = time.Now()
	m.sampleUp = m.upBytes
	m.sampleDown = m.downBytes
}
func (m *Manager) Configure(s Settings) error {
	if err := s.Validate(); err != nil {
		return err
	}
	m.mu.Lock()
	changed := m.settings.UploadMbps != s.UploadMbps || m.settings.DownloadMbps != s.DownloadMbps || m.settings.Adaptive != s.Adaptive
	modeChanged := m.settings.Mode != s.Mode
	s.Focus = cloneFocus(s.Focus)
	m.configureFocus(s.Focus)
	m.settings = s
	if changed {
		m.resetRates()
	} else if modeChanged {
		m.highUp, m.highDown, m.lowUp, m.lowDown = 0, 0, 0, 0
	}
	m.mu.Unlock()
	m.up.wake()
	m.down.wake()
	m.wakePackets()
	return nil
}
func (m *Manager) SetGames(names []string) {
	m.mu.Lock()
	if slices.Equal(m.games, names) {
		m.mu.Unlock()
		return
	}
	m.games = append([]string(nil), names...)
	m.mu.Unlock()
	m.up.wake()
	m.down.wake()
	m.wakePackets()
}
func (m *Manager) activeMode() Mode {
	if m.settings.Mode != Auto {
		return m.settings.Mode
	}
	if len(m.games) > 0 || m.hasVerifiedGame() {
		return Gaming
	}
	if m.shared > 0 {
		return Streaming
	}
	return Daily
}
func weight(mode Mode, class Class) float64 {
	if mode == Maximum {
		return 1
	}
	if class == Game {
		return 8
	}
	if class == Background {
		return .5
	}
	if class == Interactive {
		return 6
	}
	if class == Shared {
		if mode == Streaming {
			return 4
		}
		if mode == Gaming {
			return 2
		}
		return 2
	}
	return 1
}
func (m *Manager) policy(down bool, class Class) (float64, float64, int) {
	m.mu.Lock()
	defer m.mu.Unlock()
	rate := m.effectiveRate(down)
	mode := m.activeMode()
	chunk := 1200
	if mode == Maximum {
		chunk = 16384
	} else if mode == Streaming {
		chunk = 4096
	}
	return rate * 1e6 / 8, weight(mode, class), chunk
}

// Caller holds m.mu. Auto releases the calibrated and learned game limits as
// soon as the real match ends. Explicit user ceilings remain authoritative.
func (m *Manager) effectiveRate(down bool) float64 {
	return m.effectiveRateAt(down, time.Now())
}

func (m *Manager) effectiveRateAt(down bool, now time.Time) float64 {
	m.expireRate(down, now)
	rate, ceiling := m.upRate, m.settings.UploadMbps
	if down {
		rate, ceiling = m.downRate, m.settings.DownloadMbps
	}
	mode := m.activeMode()
	if mode == Maximum {
		return ceiling
	}
	if m.settings.Mode == Auto && mode != Gaming {
		rate = m.autoUpRate
		if down {
			rate = m.autoDownRate
		}
	}
	if mode == Gaming && m.settings.Focus != nil && (m.settings.Focus.Enabled || m.settings.Mode == Gaming) {
		game := m.settings.Focus.GameUploadMbps
		if down {
			game = m.settings.Focus.GameDownloadMbps
		}
		if game > 0 && (rate == 0 || game < rate) {
			rate = game
		}
	}
	if ceiling > 0 && (rate == 0 || ceiling < rate) {
		rate = ceiling
	}
	return rate
}
func (m *Manager) recordWait(d time.Duration) {
	m.mu.Lock()
	m.waits[m.waitCount%len(m.waits)] = float64(d.Microseconds()) / 1000
	m.waitCount++
	m.served++
	m.mu.Unlock()
}
func (m *Manager) addBytes(down bool, n int) {
	m.mu.Lock()
	if down {
		m.downBytes += uint64(n)
	} else {
		m.upBytes += uint64(n)
	}
	m.mu.Unlock()
}
func (m *Manager) rejectedRequest() { m.mu.Lock(); m.rejected++; m.mu.Unlock() }

// Observe consumes an actual transaction duration. Tests supply labeled fixture
// observations; production feeds authenticated USB/cellular DNS transactions.
// RTT is service query RTT, not ICMP ping. Sparse windows are not loss estimates.
func (m *Manager) Observe(now time.Time, rtt time.Duration, ok bool) {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.observe(now, rtt, ok)
}

func (m *Manager) MeasurementEpoch() uint64 {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.measurementEpoch
}

// Ignore a transaction that straddled a settings change or mobile handoff.
func (m *Manager) ObserveCurrent(epoch uint64, now time.Time, rtt time.Duration, ok bool) {
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.measurementEpoch == epoch {
		m.observe(now, rtt, ok)
	}
}

// ObserveRelayPressure records only phone TCP socket-write pressure. The caller
// must verify the authenticated relay's tcp-socket-acceptance metric marker;
// this is not a modem queue or remote acknowledgement measurement. Old network
// epochs, stale records and unbounded values never acquire authority.
func (m *Manager) ObserveRelayPressure(epoch uint64, now time.Time, pendingUploadBytes uint64, writeStall time.Duration) {
	m.mu.Lock()
	defer m.mu.Unlock()
	if epoch != m.measurementEpoch || now.Before(m.relayPressureAt) || pendingUploadBytes > 1<<30 || writeStall < 0 || writeStall > 30*time.Second {
		return
	}
	m.relayPressureAt, m.relayPendingUploadBytes, m.relayWriteStall = now, pendingUploadBytes, writeStall
}

func (m *Manager) observe(now time.Time, rtt time.Duration, ok bool) {
	m.observeSample(now, rtt, ok, 0, true)
}

func (m *Manager) observeSample(now time.Time, rtt time.Duration, ok bool, pathBaseline time.Duration, adjust bool) {
	// Invalid or out-of-order samples must not consume the byte measurement
	// window or combine congestion evidence across an outage.
	if now.Before(m.sampleAt) || (ok && (rtt <= 0 || rtt > 30*time.Second)) {
		return
	}
	if !ok {
		m.highUp, m.highDown, m.lowUp, m.lowDown = 0, 0, 0, 0
	}
	seconds := now.Sub(m.sampleAt).Seconds()
	mode := m.activeMode()
	if seconds > 5 || mode != m.observationMode {
		m.highUp, m.highDown, m.lowUp, m.lowDown = 0, 0, 0, 0
	}
	m.observationMode = mode
	upMbps, downMbps := 0.0, 0.0
	if seconds > 0 {
		upMbps = float64(m.upBytes-m.sampleUp) * 8 / 1e6 / seconds
		downMbps = float64(m.downBytes-m.sampleDown) * 8 / 1e6 / seconds
	}
	loaded := func(measured, rate, discoveryFloor float64) bool {
		if rate == 0 {
			return measured >= discoveryFloor
		}
		return measured >= rate*.6
	}
	upLoaded, downLoaded := loaded(upMbps, m.effectiveRateAt(false, now), .25), loaded(downMbps, m.effectiveRateAt(true, now), 1)
	// Mobile capacity can fall well below the configured ceiling. A sustained
	// local backlog with real traffic is load evidence even below 60% of that
	// old ceiling. Read atomics only: packet dequeue takes q.mu then m.mu.
	upBacklog, downBacklog := m.up.pending.Load() > 0, m.down.pending.Load() > 0
	for _, q := range m.packetQueues {
		if q.pending.Load() >= 8 {
			if q.down {
				downBacklog = true
			} else {
				upBacklog = true
			}
		}
	}
	upPressure := upBacklog && upMbps >= .25
	downPressure := downBacklog && downMbps >= .25
	relayFresh := !m.relayPressureAt.IsZero() && !now.Before(m.relayPressureAt) && now.Sub(m.relayPressureAt) <= 2*time.Second
	if relayFresh && m.relayPendingUploadBytes >= 4096 && m.relayWriteStall >= 100*time.Millisecond {
		// A USB burst may already be accepted by the phone while its cellular
		// write is still blocked. Retain actual recent host throughput as the
		// load evidence; neither a zero-rate stalled write nor idle RTT invents
		// a capacity estimate.
		recentUp := upMbps
		for _, o := range m.observations {
			if now.Sub(o.at) <= 10*time.Second {
				recentUp = math.Max(recentUp, o.upMbps)
			}
		}
		upPressure = upPressure || recentUp >= .25
	}
	upLoaded, downLoaded = upLoaded || upPressure, downLoaded || downPressure
	m.sampleAt = now
	m.sampleUp = m.upBytes
	m.sampleDown = m.downBytes
	m.observations = append(m.observations, observation{now, rtt, ok, upMbps, downMbps})
	cut := now.Add(-120 * time.Second)
	i := 0
	for i < len(m.observations) && m.observations[i].at.Before(cut) {
		i++
	}
	m.observations = m.observations[i:]
	if len(m.observations) > 120 {
		m.observations = m.observations[len(m.observations)-120:]
	}
	if ok {
		m.lastSuccess = now
		v := float64(rtt.Microseconds()) / 1000
		if m.lastRTT > 0 {
			m.jitter += (math.Abs(v-m.lastRTT) - m.jitter) / 8
		}
		m.lastRTT = v
	}
	autoGeneral := m.settings.Mode == Auto && m.activeMode() != Gaming
	if autoGeneral {
		// Learned work/video protection expires after a genuinely idle period.
		// This releases an old evening limit before a later transfer without
		// treating idle signal strength or RTT as a capacity measurement.
		releaseIdle := func(rate *float64, idleSince *time.Time, ceiling, throughput float64, pressure bool) {
			if throughput < .125 && !pressure {
				if idleSince.IsZero() {
					*idleSince = now
				}
				if now.Sub(*idleSince) >= 30*time.Second {
					*rate = ceiling
					if idleSince == &m.autoUpIdle {
						m.rateGuards[1][0] = rateGuard{}
					} else {
						m.rateGuards[1][1] = rateGuard{}
					}
				}
			} else {
				*idleSince = time.Time{}
			}
		}
		releaseIdle(&m.autoUpRate, &m.autoUpIdle, m.settings.UploadMbps, upMbps, upPressure || upBacklog)
		releaseIdle(&m.autoDownRate, &m.autoDownIdle, m.settings.DownloadMbps, downMbps, downPressure || downBacklog)
	}
	// DNS service time alone must never throttle even an explicitly selected game.
	if !adjust || !m.settings.Adaptive || m.activeMode() == Maximum || pathBaseline <= 0 || !ok {
		m.highUp, m.highDown, m.lowUp, m.lowDown = 0, 0, 0, 0
		return
	}
	baseline := []time.Duration{}
	for _, o := range m.observations {
		if o.ok {
			baseline = append(baseline, o.rtt)
		}
	}
	valid := len(baseline)
	sort.Slice(baseline, func(i, j int) bool { return baseline[i] < baseline[j] })
	base := rtt
	if valid > 0 {
		base = baseline[(valid-1)/5]
	}
	if pathBaseline > 0 {
		base = pathBaseline
	}
	target := max(20*time.Millisecond, base/4)
	if valid < 5 {
		return
	}
	m.checkRateBenefit(false, now, rtt-base)
	m.checkRateBenefit(true, now, rtt-base)
	count := func(high, low *int, loaded bool, throughput, rate float64) {
		if loaded && rtt > base+target {
			*high = min(*high+1, 3)
		} else {
			*high = 0
		}
		// Only raise the cap when this direction can use more throughput.
		if rate > 0 && throughput >= rate*.75 && rtt < base+10*time.Millisecond {
			*low = min(*low+1, 10)
		} else {
			*low = 0
		}
	}
	count(&m.highUp, &m.lowUp, upLoaded, upMbps, m.effectiveRateAt(false, now))
	count(&m.highDown, &m.lowDown, downLoaded, downMbps, m.effectiveRateAt(true, now))
	cooldown := 2 * time.Second
	if pathBaseline > 0 {
		cooldown = 750 * time.Millisecond
	}
	if now.Sub(m.lastAdjustment) < cooldown {
		return
	}
	// Rate estimates come from actual bytes, not advertised 5G signal strength.
	// A zero user ceiling starts unlimited; congestion discovers a working rate.
	adjusted := false
	if m.highUp >= 3 || m.highDown >= 3 {
		reduce := func(current, ceiling, measured float64, down bool) float64 {
			_, guard, _ := m.guardedRate(down)
			if guard.suspended {
				return current
			}
			if !guard.started.IsZero() {
				guard.evidence = now
				return current
			}
			pressure := upPressure
			if down {
				pressure = downPressure
			}
			if current == 0 || pressure {
				floor := .25
				if down {
					floor = 1
				}
				// Learn from a recent window rather than one quiet transfer interval.
				rates := []float64{}
				if measured >= floor {
					rates = append(rates, measured)
				}
				for _, o := range m.observations {
					if now.Sub(o.at) <= 10*time.Second {
						v := o.upMbps
						if down {
							v = o.downMbps
						}
						if v >= floor {
							rates = append(rates, v)
						}
					}
				}
				if len(rates) == 0 {
					return current
				}
				sort.Float64s(rates)
				learned := rates[(len(rates)-1)*4/5]
				if current == 0 {
					current = learned
				} else {
					current = math.Min(current, learned)
				}
			}
			next := math.Min(10000, math.Max(.1, current*.85))
			if ceiling > 0 {
				next = math.Min(ceiling, next)
			}
			*guard = rateGuard{started: now, evidence: now, anchor: current, delay: rtt - base}
			return next
		}
		if m.highUp >= 3 {
			next := reduce(m.effectiveRateAt(false, now), m.settings.UploadMbps, upMbps, false)
			if autoGeneral {
				m.autoUpRate = next
			} else {
				m.upRate = next
			}
			m.highUp = 0
		}
		if m.highDown >= 3 {
			next := reduce(m.effectiveRateAt(true, now), m.settings.DownloadMbps, downMbps, true)
			if autoGeneral {
				m.autoDownRate = next
			} else {
				m.downRate = next
			}
			m.highDown = 0
		}
		adjusted = true
	} else if m.lowUp >= 10 || m.lowDown >= 10 {
		increase := func(current, ceiling float64, down bool) float64 {
			if current == 0 {
				return ceiling
			}
			gain, step := 1.08, .1
			if pathBaseline > 0 && m.activeMode() == Gaming {
				gain, step = 1.025, .025
			}
			next := math.Min(10000, current*gain+step)
			_, guard, _ := m.guardedRate(down)
			if !guard.started.IsZero() && next >= guard.anchor {
				*guard = rateGuard{}
				return ceiling
			}
			if ceiling > 0 {
				next = math.Min(ceiling, next)
			}
			return next
		}
		if m.lowUp >= 10 {
			next := increase(m.effectiveRateAt(false, now), m.settings.UploadMbps, false)
			if autoGeneral {
				m.autoUpRate = next
			} else {
				m.upRate = next
			}
			m.lowUp = 0
		}
		if m.lowDown >= 10 {
			next := increase(m.effectiveRateAt(true, now), m.settings.DownloadMbps, true)
			if autoGeneral {
				m.autoDownRate = next
			} else {
				m.downRate = next
			}
			m.lowDown = 0
		}
		adjusted = true
	}
	if adjusted {
		m.lastAdjustment = now
		m.up.wake()
		m.down.wake()
		for _, q := range m.packetQueues {
			q.notify()
		}
	}

}
func (m *Manager) Snapshot() Snapshot {
	return m.snapshotAt(time.Now())
}
func (m *Manager) snapshotAt(now time.Time) Snapshot {
	m.mu.Lock()
	defer m.mu.Unlock()
	seconds := now.Sub(m.lastSnapshot).Seconds()
	up, down := 0.0, 0.0
	if seconds > 0 {
		up = float64(m.upBytes-m.lastUp) * 8 / 1e6 / seconds
		down = float64(m.downBytes-m.lastDown) * 8 / 1e6 / seconds
	}
	m.lastUp = m.upBytes
	m.lastDown = m.downBytes
	m.lastSnapshot = now
	s := Snapshot{AQM: "socket-pacing", VisibleHosts: len(m.visibleHosts), CoDelDrops: m.codelDrops.Load(), OverlimitDrops: m.overlimitDrops.Load(), PacketPending: m.packetPending.Load(), Type: "traffic", Requested: m.settings.Mode, Active: m.activeMode(), Settings: m.settings, Games: append([]string{}, m.games...), Uploaded: m.upBytes, Downloaded: m.downBytes, UploadMbps: up, DownloadMbps: down, UploadCeilingMbps: m.upRate, DownloadCeilingMbps: m.downRate, ActiveFlows: m.active, Pending: int(m.up.pending.Load() + m.down.pending.Load()), Served: m.served, Rejected: m.rejected}
	m.sequence++
	s.AdaptiveController = "host-bounded-v1"
	s.UploadCeilingMbps, s.DownloadCeilingMbps = m.effectiveRateAt(false, now), m.effectiveRateAt(true, now)
	s.AdaptiveState = "monitoring"
	for _, down := range []bool{false, true} {
		_, guard, _ := m.guardedRate(down)
		if guard.suspended && s.AdaptiveState != "protecting" {
			s.AdaptiveState = "priority-only"
		}
		if !guard.started.IsZero() {
			s.AdaptiveState = "protecting"
		}
	}
	if !m.settings.Adaptive || s.Active == Maximum {
		s.AdaptiveState = "off"
	}
	s.SessionID, s.Sequence = m.sessionID, m.sequence
	s.ProbeMetric = "DNS transaction"
	s.PathMeasurementSequence = m.pathSequence
	if !m.pathAt.IsZero() {
		age := math.Max(0, now.Sub(m.pathAt).Seconds()*1000)
		s.PathMeasurementAgeMs = &age
	}
	if m.pathMeasured && now.Sub(m.pathAt) <= 2*time.Second {
		s.ProbeMetric = "cellular UDP path · two reflectors"
		v := m.pathDelay
		s.PathQueueDelayMs = &v
		s.PathDelayLowerBound = m.pathLowerBound
		s.PathMeasurementValid = true
	}
	if !m.relayPressureAt.IsZero() && !now.Before(m.relayPressureAt) && now.Sub(m.relayPressureAt) <= 2*time.Second {
		s.RelayUploadPendingBytes = m.relayPendingUploadBytes
		s.RelayUploadWriteStallMs = float64(m.relayWriteStall) / float64(time.Millisecond)
	}
	s.HostUsage, s.OtherHostBytes = m.hostUsageSnapshot(), m.otherHostBytes
	if len(m.packetQueues) > 0 {
		_, o, active := m.focusState(now)
		active = active && s.Active == Gaming
		s.GameFocusActive = active
		s.GamePackets = m.focus.gamePackets.Load()
		s.BackgroundPackets = m.focus.backgroundPackets.Load()
		s.FocusStatus = "Oyun odağı bekliyor"
		if o != nil {
			s.FocusStatus = o.Status
		}
		if active {
			s.FocusStatus = "Doğrulanmış süreç akışları öncelikli"
		}
		s.AQM = "host-fair CoDel IPv4"
	}
	if s.Active == Maximum {
		s.UploadCeilingMbps = m.settings.UploadMbps
		s.DownloadCeilingMbps = m.settings.DownloadMbps
	}
	valid, lost := 0, 0
	for _, o := range m.observations {
		if now.Sub(o.at) > 120*time.Second {
			continue
		}
		if o.ok {
			valid++
		} else {
			lost++
		}
	}
	s.ProbeSamples = valid + lost
	if valid > 0 && now.Sub(m.lastSuccess) < 5*time.Second {
		r, j := m.lastRTT, m.jitter
		s.QueryRTTMs = &r
		if valid >= 2 {
			s.JitterMs = &j
		}
	}
	if valid+lost >= 20 {
		loss := float64(lost) * 100 / float64(valid+lost)
		s.ProbeLossPercent = &loss
	}
	n := min(m.waitCount, len(m.waits))
	v := append([]float64(nil), m.waits[:n]...)
	sort.Float64s(v)
	if n > 0 {
		s.QueueP50Ms = v[(n-1)*50/100]
		s.QueueP95Ms = v[(n-1)*95/100]
		s.QueueP99Ms = v[(n-1)*99/100]
	}
	return s
}
func (m *Manager) Close() {
	m.up.close()
	m.down.close()
	m.mu.Lock()
	queues := append([]*PacketQueue(nil), m.packetQueues...)
	m.mu.Unlock()
	for _, q := range queues {
		q.Close()
	}
}
func (m *Manager) Settings() Settings { m.mu.Lock(); defer m.mu.Unlock(); return m.settings }

func (m *Manager) ResetMeasurements() {
	m.mu.Lock()
	m.observations = nil
	m.pathHistory = nil
	m.pathMeasured = false
	m.pathAt = time.Time{}
	m.pathSequence++
	m.pathLowerBound = false
	m.relayPressureAt = time.Time{}
	m.relayPendingUploadBytes, m.relayWriteStall = 0, 0
	m.pathDelay = 0
	m.lastRTT = 0
	m.jitter = 0
	m.lastSuccess = time.Time{}
	m.resetRates()
	m.mu.Unlock()
	m.up.wake()
	m.down.wake()
	m.wakePackets()
}

func (m *Manager) wakePackets() {
	m.mu.Lock()
	defer m.mu.Unlock()
	for _, q := range m.packetQueues {
		q.notify()
	}
}

func (m *Manager) visibleHost(host uint32) {
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.visibleHosts == nil {
		m.visibleHosts = map[uint32]struct{}{}
	}
	if len(m.visibleHosts) < 1024 {
		m.visibleHosts[host] = struct{}{}
	}
}
