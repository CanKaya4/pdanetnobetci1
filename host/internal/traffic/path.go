package traffic

import (
	"sort"
	"time"
)

type PathSample struct {
	Reflector string
	RTT       time.Duration
	OK        bool
	TimedOut  bool
}
type pathObservation struct {
	at  time.Time
	rtt time.Duration
}

// Compare each reflector to its own baseline. A slow DNS service or one bad
// reflector cannot alone throttle the line. Both paths must show persistent
// delay, alongside actual traffic load, before the shared rate changes.
func (m *Manager) ObservePaths(epoch uint64, now time.Time, samples [2]PathSample) {
	m.mu.Lock()
	defer m.mu.Unlock()
	if epoch != m.measurementEpoch || !now.After(m.sampleAt) {
		return
	}
	previousDelay, previousJitter, wasMeasured := m.pathDelay, m.jitter, m.pathMeasured
	m.pathSequence++
	m.pathAt = now
	m.pathMeasured, m.pathLowerBound, m.pathDelay = false, false, 0
	if m.pathHistory == nil {
		m.pathHistory = make(map[string][]pathObservation)
	}
	valid, ready := 0, 0
	var chosenRTT, chosenBase, bestExcess time.Duration
	var lowestRTT time.Duration
	seen := map[string]bool{}
	timeouts := 0
	for _, sample := range samples {
		if (sample.Reflector != "1.1.1.1" && sample.Reflector != "8.8.8.8") || seen[sample.Reflector] {
			continue
		}
		seen[sample.Reflector] = true
		if !sample.OK {
			history := m.pathHistory[sample.Reflector]
			// A timeout is a lower bound on delay only on a recently healthy
			// association. A disconnected phone or rejected reflector is not.
			if !sample.TimedOut || len(history) < 5 || now.Sub(history[len(history)-1].at) > 10*time.Second {
				continue
			}
			sample.RTT = 800 * time.Millisecond
			timeouts++
		}
		if sample.RTT <= 0 || sample.RTT > time.Second {
			continue
		}
		valid++
		if lowestRTT == 0 || sample.RTT < lowestRTT {
			lowestRTT = sample.RTT
		}
		history := m.pathHistory[sample.Reflector]
		cut := now.Add(-120 * time.Second)
		for len(history) > 0 && history[0].at.Before(cut) {
			history = history[1:]
		}
		if sample.OK {
			history = append(history, pathObservation{now, sample.RTT})
		}
		if len(history) > 480 {
			history = history[len(history)-480:]
		}
		m.pathHistory[sample.Reflector] = history
		if len(history) < 5 {
			continue
		}
		rtts := make([]time.Duration, len(history))
		for i, o := range history {
			rtts[i] = o.rtt
		}
		sort.Slice(rtts, func(i, j int) bool { return rtts[i] < rtts[j] })
		base := rtts[(len(rtts)-1)/10]
		excess := max(0, sample.RTT-base)
		if ready == 0 || excess < bestExcess {
			chosenRTT, chosenBase, bestExcess = sample.RTT, base, excess
		}
		ready++
	}
	// Warm-up/partial rounds still provide RTT telemetry and consume the byte
	// sample window, but cannot be used as congestion evidence.
	if valid == 0 {
		m.observeSample(now, 0, false, 0, false)
		return
	}
	if ready == 2 {
		m.observeSample(now, chosenRTT, true, chosenBase, true)
		// Preserve measurement failure statistics; a timeout is never shown
		// as a successful 800 ms response.
		if timeouts > 0 {
			m.observations[len(m.observations)-1].ok = false
		}
		m.pathDelay = float64(bestExcess) / float64(time.Millisecond)
		m.pathMeasured = true
		m.pathLowerBound = timeouts == valid
		m.jitter = previousJitter
		if wasMeasured {
			m.jitter += (abs(m.pathDelay-previousDelay) - m.jitter) / 8
		}
	} else {
		m.highUp, m.highDown, m.lowUp, m.lowDown = 0, 0, 0, 0
		m.observeSample(now, lowestRTT, true, 0, false)
	}
	if timeouts < valid {
		m.lastRTT = float64(lowestRTT) / float64(time.Millisecond)
	}
	if timeouts == valid {
		m.lastSuccess = time.Time{}
	}
}

func abs(v float64) float64 {
	if v < 0 {
		return -v
	}
	return v
}
