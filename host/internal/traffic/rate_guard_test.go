package traffic

import (
	"testing"
	"time"
)

func measuredPaths(m *Manager, now time.Time, rtt time.Duration, ok bool) {
	m.ObservePaths(m.MeasurementEpoch(), now, [2]PathSample{
		{"1.1.1.1", rtt, ok, false}, {"8.8.8.8", rtt + 40*time.Millisecond, ok, false},
	})
}

func congestedGuard(t *testing.T, mode Mode, ceiling float64) (*Manager, time.Time, float64) {
	t.Helper()
	m := manager(t, Settings{Mode: mode, Adaptive: true, UploadMbps: ceiling})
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
	cap := m.snapshotAt(now).UploadCeilingMbps
	if cap <= 0 || (ceiling > 0 && cap >= ceiling) {
		t.Fatal("fixture did not reproduce loaded congestion", cap)
	}
	return m, now, cap
}

func TestShapedThroughputCannotRepeatedlyCutItsOwnRate(t *testing.T) {
	for _, mode := range []Mode{Auto, Gaming} {
		m, now, first := congestedGuard(t, mode, 0)
		for range 80 {
			now = now.Add(250 * time.Millisecond)
			m.addBytes(false, int(first*1e6/8*.25))
			pathRound(m, now, 100*time.Millisecond)
			if cap := m.snapshotAt(now).UploadCeilingMbps; cap > 0 && cap < first {
				t.Fatal("automatic rate collapsed from its own shaped throughput", mode, first, cap)
			}
		}
	}
}

func TestMissingEvidenceReleasesLearnedRateButKeepsExplicitCeiling(t *testing.T) {
	for _, mode := range []Mode{Auto, Gaming} {
		for _, ceiling := range []float64{0, 10} {
			m, now, learned := congestedGuard(t, mode, ceiling)
			if m.snapshotAt(now.Add(7*time.Second)).UploadCeilingMbps != learned {
				t.Fatal("guard expired before its lease")
			}
			if cap := m.snapshotAt(now.Add(8 * time.Second)).UploadCeilingMbps; cap != ceiling {
				t.Fatal("missing evidence retained learned rate or removed explicit ceiling", mode, ceiling, cap)
			}
		}
	}
}

func TestHealthyDemandRestoresUncappedTransfer(t *testing.T) {
	m, now, _ := congestedGuard(t, Auto, 0)
	for range 32 {
		now = now.Add(250 * time.Millisecond)
		m.addBytes(false, 250000)
		pathRound(m, now, 0)
	}
	if m.snapshotAt(now).UploadCeilingMbps != 0 {
		t.Fatal("healthy connection retained an arbitrary learned speed limit")
	}
}

func TestDNSAndDuplicatePathSamplesCannotAcquireRateAuthority(t *testing.T) {
	m := manager(t, Settings{Mode: Gaming, Adaptive: true})
	now := m.sampleAt
	for range 20 {
		now = now.Add(time.Second)
		m.addBytes(false, 1250000)
		m.Observe(now, 300*time.Millisecond, true)
	}
	if m.snapshotAt(now).UploadCeilingMbps != 0 {
		t.Fatal("DNS transaction delay throttled the connection")
	}
	m, now, _ = congestedGuard(t, Auto, 0)
	sequence := m.snapshotAt(now).PathMeasurementSequence
	for range 20 {
		pathRound(m, now, 100*time.Millisecond)
	}
	if m.snapshotAt(now).PathMeasurementSequence != sequence || m.snapshotAt(now.Add(8*time.Second)).UploadCeilingMbps != 0 {
		t.Fatal("duplicate evidence renewed or advanced adaptive authority")
	}
}
