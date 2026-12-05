package traffic

import (
	"context"
	"testing"
	"time"
)

func pathRound(m *Manager, now time.Time, delay time.Duration) {
	m.ObservePaths(m.MeasurementEpoch(), now, [2]PathSample{
		{"1.1.1.1", 20*time.Millisecond + delay, true, false},
		{"8.8.8.8", 60*time.Millisecond + delay, true, false},
	})
}

func TestAutoWorkAndVideoLearnOnlyCongestedDirectionFromDualPaths(t *testing.T) {
	for _, shared := range []bool{false, true} {
		for _, down := range []bool{false, true} {
			m := manager(t, Settings{Mode: Auto, Adaptive: true})
			if shared {
				f := m.Flow(context.Background(), Shared)
				defer f.Close()
			}
			now := m.sampleAt
			for range 6 {
				now = now.Add(250 * time.Millisecond)
				pathRound(m, now, 0)
			}
			for range 3 {
				now = now.Add(250 * time.Millisecond)
				m.addBytes(down, 312500)
				pathRound(m, now, 100*time.Millisecond)
			}
			s := m.snapshotAt(now)
			active := Daily
			if shared {
				active = Streaming
			}
			if s.Active != active {
				t.Fatal("wrong automatic profile", s.Active)
			}
			busy, idle := s.UploadCeilingMbps, s.DownloadCeilingMbps
			if down {
				busy, idle = idle, busy
			}
			if busy <= 0 || busy >= 10 || idle != 0 {
				t.Fatal("missing directional automatic learning", s)
			}
		}
	}
}

func TestAutoWorkRejectsIdleOnePathLegacyDNSAndMaximum(t *testing.T) {
	m := manager(t, Settings{Mode: Auto, Adaptive: true})
	now := m.sampleAt
	for range 6 {
		now = now.Add(250 * time.Millisecond)
		pathRound(m, now, 0)
	}
	for range 6 {
		now = now.Add(250 * time.Millisecond)
		pathRound(m, now, 100*time.Millisecond)
	}
	for range 6 {
		now = now.Add(250 * time.Millisecond)
		m.addBytes(false, 312500)
		m.ObservePaths(m.MeasurementEpoch(), now, [2]PathSample{{"1.1.1.1", 200 * time.Millisecond, true, false}, {"8.8.8.8", 60 * time.Millisecond, true, false}})
	}
	for range 6 {
		now = now.Add(250 * time.Millisecond)
		m.addBytes(false, 312500)
		m.Observe(now, 400*time.Millisecond, true)
	}
	if s := m.snapshotAt(now); s.UploadCeilingMbps != 0 || s.DownloadCeilingMbps != 0 {
		t.Fatal("non-consensus evidence throttled Auto", s)
	}
	if err := m.Configure(Settings{Mode: Maximum, Adaptive: true}); err != nil {
		t.Fatal(err)
	}
	for range 6 {
		now = now.Add(250 * time.Millisecond)
		m.addBytes(false, 312500)
		pathRound(m, now, 200*time.Millisecond)
	}
	if m.snapshotAt(now).UploadCeilingMbps != 0 {
		t.Fatal("maximum retained automatic control")
	}
}

func TestAutoWorkLearningIsIndependentOfGameCalibrationAndExpiresAfterIdle(t *testing.T) {
	m := manager(t, Settings{Mode: Auto, Adaptive: true, Focus: &FocusSettings{Enabled: true, BackgroundMbps: 2, GameUploadMbps: 8, GameDownloadMbps: 50}})
	now := m.sampleAt
	for range 6 {
		now = now.Add(250 * time.Millisecond)
		pathRound(m, now, 0)
	}
	for range 3 {
		now = now.Add(250 * time.Millisecond)
		m.addBytes(false, 312500)
		pathRound(m, now, 100*time.Millisecond)
	}
	learned := m.snapshotAt(now).UploadCeilingMbps
	if learned <= 0 {
		t.Fatal("work limit not learned")
	}
	m.SetGames([]string{"fixture game"})
	if m.snapshotAt(now).UploadCeilingMbps != 8 {
		t.Fatal("work limit replaced game calibration")
	}
	m.mu.Lock()
	m.upRate = 3
	m.mu.Unlock()
	m.SetGames(nil)
	if m.snapshotAt(now).UploadCeilingMbps != learned {
		t.Fatal("game reduction leaked into daily use")
	}
	for range 33 {
		now = now.Add(time.Second)
		pathRound(m, now, 0)
	}
	if m.snapshotAt(now).UploadCeilingMbps != 0 {
		t.Fatal("idle retained old work cap")
	}
}

func TestAutoWorkRecoversOnlyUnderHealthyDemand(t *testing.T) {
	m := manager(t, Settings{Mode: Auto, Adaptive: true, UploadMbps: 10, DownloadMbps: 100})
	now := m.sampleAt
	for range 6 {
		now = now.Add(250 * time.Millisecond)
		pathRound(m, now, 0)
	}
	for range 3 {
		now = now.Add(250 * time.Millisecond)
		m.addBytes(false, 312500)
		pathRound(m, now, 100*time.Millisecond)
	}
	before := m.snapshotAt(now).UploadCeilingMbps
	for range 9 {
		now = now.Add(250 * time.Millisecond)
		m.addBytes(false, 250000)
		pathRound(m, now, 0)
	}
	if m.snapshotAt(now).UploadCeilingMbps != before {
		t.Fatal("recovery hysteresis skipped")
	}
	now = now.Add(250 * time.Millisecond)
	m.addBytes(false, 250000)
	pathRound(m, now, 0)
	if s := m.snapshotAt(now); s.UploadCeilingMbps <= before || s.UploadCeilingMbps > 10 || s.DownloadCeilingMbps != 100 {
		t.Fatal("healthy directional demand did not recover", s)
	}
}

func TestAdaptiveEvidenceCannotCrossProfileOrLongMeasurementGap(t *testing.T) {
	m := manager(t, Settings{Mode: Auto, Adaptive: true, Focus: &FocusSettings{Enabled: true, BackgroundMbps: 2, GameUploadMbps: 8}})
	now := m.sampleAt
	for range 6 {
		now = now.Add(250 * time.Millisecond)
		pathRound(m, now, 0)
	}
	for range 2 {
		now = now.Add(250 * time.Millisecond)
		m.addBytes(false, 312500)
		pathRound(m, now, 100*time.Millisecond)
	}
	m.SetGames([]string{"fixture game"})
	now = now.Add(250 * time.Millisecond)
	m.addBytes(false, 312500)
	pathRound(m, now, 100*time.Millisecond)
	if m.snapshotAt(now).UploadCeilingMbps != 8 {
		t.Fatal("work congestion evidence crossed into a new game profile")
	}
	now = now.Add(250 * time.Millisecond)
	m.addBytes(false, 312500)
	pathRound(m, now, 100*time.Millisecond)
	now = now.Add(6 * time.Second)
	m.addBytes(false, 7500000)
	pathRound(m, now, 100*time.Millisecond)
	if m.snapshotAt(now).UploadCeilingMbps != 8 {
		t.Fatal("congestion evidence crossed an unmeasured gap")
	}
}

func TestRelaySocketPressureKeepsRecentBurstDirectionalWithoutInventingLoad(t *testing.T) {
	for _, pressure := range []bool{false, true} {
		m := manager(t, Settings{Mode: Auto, Adaptive: true})
		now := m.sampleAt
		epoch := m.MeasurementEpoch()
		for range 6 {
			now = now.Add(250 * time.Millisecond)
			pathRound(m, now, 0)
		}
		now = now.Add(250 * time.Millisecond)
		m.addBytes(false, 312500)
		pathRound(m, now, 100*time.Millisecond)
		for range 2 {
			now = now.Add(250 * time.Millisecond)
			if pressure {
				m.ObserveRelayPressure(epoch, now, 16384, 200*time.Millisecond)
			}
			pathRound(m, now, 100*time.Millisecond)
		}
		s := m.snapshotAt(now)
		if pressure && (s.UploadCeilingMbps < 8 || s.UploadCeilingMbps >= 10 || s.DownloadCeilingMbps != 0) {
			t.Fatal("blocked phone write lost burst evidence", s)
		}
		if !pressure && s.UploadCeilingMbps != 0 {
			t.Fatal("quiet host invented pending phone load", s)
		}
		if pressure && s.RelayUploadPendingBytes != 16384 {
			t.Fatal("fresh pressure telemetry missing")
		}
		if m.snapshotAt(now.Add(3*time.Second)).RelayUploadPendingBytes != 0 {
			t.Fatal("stale socket pressure remained live")
		}
		m.ResetMeasurements()
		m.ObserveRelayPressure(epoch, now.Add(4*time.Second), 16384, time.Second)
		if m.snapshotAt(now.Add(4*time.Second)).RelayUploadPendingBytes != 0 {
			t.Fatal("old network pressure survived handoff")
		}
	}
	// Stalled writes without any genuine recently transferred bytes cannot
	// manufacture load or capacity, even with two delayed paths.
	m := manager(t, Settings{Mode: Auto, Adaptive: true})
	now := m.sampleAt
	for range 6 {
		now = now.Add(250 * time.Millisecond)
		pathRound(m, now, 0)
	}
	for range 6 {
		now = now.Add(250 * time.Millisecond)
		m.ObserveRelayPressure(m.MeasurementEpoch(), now, 16384, time.Second)
		pathRound(m, now, 100*time.Millisecond)
	}
	if m.snapshotAt(now).UploadCeilingMbps != 0 {
		t.Fatal("blocked zero-byte history invented capacity")
	}
}

func TestPathTelemetryInvalidatesPartialFailureExpiryAndOldEpoch(t *testing.T) {
	m := manager(t, Settings{Mode: Auto, Adaptive: true})
	now := m.sampleAt
	for range 6 {
		now = now.Add(250 * time.Millisecond)
		pathRound(m, now, 0)
	}
	s := m.snapshotAt(now)
	if !s.PathMeasurementValid || s.PathQueueDelayMs == nil || s.PathMeasurementAgeMs == nil || *s.PathMeasurementAgeMs != 0 {
		t.Fatal("fresh dual-path telemetry missing", s)
	}
	seq := s.PathMeasurementSequence
	s = m.snapshotAt(now.Add(3 * time.Second))
	if s.PathMeasurementValid || s.PathQueueDelayMs != nil || s.PathMeasurementAgeMs == nil || *s.PathMeasurementAgeMs != 3000 {
		t.Fatal("expired path masquerades as live", s)
	}
	now = now.Add(250 * time.Millisecond)
	m.ObservePaths(m.MeasurementEpoch(), now, [2]PathSample{{"1.1.1.1", 100 * time.Millisecond, true, false}, {"8.8.8.8", 0, false, false}})
	s = m.snapshotAt(now)
	if s.PathMeasurementValid || s.PathQueueDelayMs != nil || s.PathMeasurementSequence <= seq {
		t.Fatal("partial round retained stale path", s)
	}
	epoch := m.MeasurementEpoch()
	m.ResetMeasurements()
	seq = m.snapshotAt(now).PathMeasurementSequence
	pathRound(m, now.Add(250*time.Millisecond), 0)
	m.ObservePaths(epoch, now.Add(500*time.Millisecond), [2]PathSample{{"1.1.1.1", 20 * time.Millisecond, true, false}, {"8.8.8.8", 60 * time.Millisecond, true, false}})
	if m.snapshotAt(now).PathMeasurementSequence != seq+1 {
		t.Fatal("old epoch advanced path evidence")
	}
}
