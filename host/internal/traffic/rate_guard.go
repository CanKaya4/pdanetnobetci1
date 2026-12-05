package traffic

import "time"

const adaptiveRateLease = 8 * time.Second
const adaptiveRateEpisode = 30 * time.Second

// A throughput sample is demand, not line capacity. Once we shape that demand,
// repeatedly multiplying it by 0.85 creates a self-inflicted slow connection.
// A guard therefore makes only one reduction per bounded congestion episode.
type rateGuard struct {
	started, evidence time.Time
	anchor            float64
	delay             time.Duration
	suspended         bool
	healthy           int
}

// Caller holds m.mu. Work/video and game calibration remain independent.
func (m *Manager) guardedRate(down bool) (*float64, *rateGuard, float64) {
	group, direction := 0, 0
	if down {
		direction = 1
	}
	if m.settings.Mode == Auto && m.activeMode() != Gaming {
		group = 1
		if down {
			return &m.autoDownRate, &m.rateGuards[group][direction], m.settings.DownloadMbps
		}
		return &m.autoUpRate, &m.rateGuards[group][direction], m.settings.UploadMbps
	}
	if down {
		return &m.downRate, &m.rateGuards[group][direction], m.settings.DownloadMbps
	}
	return &m.upRate, &m.rateGuards[group][direction], m.settings.UploadMbps
}

func (m *Manager) releaseRate(down bool) {
	rate, guard, ceiling := m.guardedRate(down)
	*rate, *guard = ceiling, rateGuard{}
	if down {
		m.highDown, m.lowDown = 0, 0
	} else {
		m.highUp, m.lowUp = 0, 0
	}
}

func (m *Manager) expireRate(down bool, now time.Time) {
	_, guard, _ := m.guardedRate(down)
	if !guard.started.IsZero() && (now.Sub(guard.evidence) >= adaptiveRateLease || now.Sub(guard.started) >= adaptiveRateEpisode) {
		m.releaseRate(down)
	}
}

// Common delay can come from a radio/ISP condition local pacing cannot improve.
// Stop an unhelpful trial; wait for healthy paths before trying again.
func (m *Manager) checkRateBenefit(down bool, now time.Time, excess time.Duration) {
	_, guard, _ := m.guardedRate(down)
	if guard.suspended {
		if excess <= 10*time.Millisecond {
			guard.healthy++
		} else {
			guard.healthy = 0
		}
		if guard.healthy >= 10 {
			*guard = rateGuard{}
		}
		return
	}
	if !guard.started.IsZero() && now.Sub(guard.started) >= 3*time.Second && excess > 20*time.Millisecond && excess >= guard.delay*4/5 {
		m.releaseRate(down)
		_, guard, _ = m.guardedRate(down)
		guard.suspended = true
		m.up.wake()
		m.down.wake()
		for _, q := range m.packetQueues {
			q.notify()
		}
	}
}
