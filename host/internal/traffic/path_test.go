package traffic

import (
	"testing"
	"time"
)

func TestPathConsensusIgnoresSingleReflectorAndIdleDelay(t *testing.T) {
	m := manager(t, Settings{Mode: Gaming, UploadMbps: 10, DownloadMbps: 100, Adaptive: true})
	now := m.sampleAt
	sample := func(up, down int, a, b time.Duration, ok bool) {
		now = now.Add(250 * time.Millisecond)
		m.addBytes(false, up)
		m.addBytes(true, down)
		m.ObservePaths(m.MeasurementEpoch(), now, [2]PathSample{{"1.1.1.1", a, true, false}, {"8.8.8.8", b, ok, false}})
	}
	for range 8 {
		sample(0, 0, 20*time.Millisecond, 60*time.Millisecond, true)
	}
	for range 10 {
		sample(300000, 0, 200*time.Millisecond, 60*time.Millisecond, true)
	}
	if m.Snapshot().UploadCeilingMbps != 10 {
		t.Fatal("one slow reflector reduced capacity")
	}
	for range 5 {
		sample(0, 0, 200*time.Millisecond, 240*time.Millisecond, true)
	}
	if m.Snapshot().UploadCeilingMbps != 10 {
		t.Fatal("idle radio/server delay reduced capacity")
	}
	for range 3 {
		sample(300000, 0, 200*time.Millisecond, 240*time.Millisecond, true)
	}
	if s := m.Snapshot(); s.UploadCeilingMbps >= 10 || s.DownloadCeilingMbps != 100 || s.ProbeMetric == "DNS transaction" {
		t.Fatal("fast, directional path backoff missing", s)
	}
}
func TestPathPartialRoundsAndHandoffsCannotCarryCongestion(t *testing.T) {
	m := manager(t, Settings{Mode: Gaming, UploadMbps: 10, Adaptive: true})
	now := m.sampleAt
	epoch := m.MeasurementEpoch()
	run := func(a, b time.Duration, ok bool) {
		now = now.Add(250 * time.Millisecond)
		m.addBytes(false, 300000)
		m.ObservePaths(epoch, now, [2]PathSample{{"1.1.1.1", a, true, false}, {"8.8.8.8", b, ok, false}})
	}
	for range 6 {
		run(20*time.Millisecond, 40*time.Millisecond, true)
	}
	for range 2 {
		run(100*time.Millisecond, 120*time.Millisecond, true)
	}
	run(100*time.Millisecond, 0, false)
	run(100*time.Millisecond, 120*time.Millisecond, true)
	if m.Snapshot().UploadCeilingMbps != 10 {
		t.Fatal("congestion evidence survived partial measurement")
	}
	m.ResetMeasurements()
	run(100*time.Millisecond, 120*time.Millisecond, true)
	if s := m.Snapshot(); s.ProbeSamples != 0 || s.PathQueueDelayMs != nil {
		t.Fatal("old network sample survived reset", s)
	}
}
func TestLoadedTimeoutsReduceOnlyRecentlyMeasuredBusyDirection(t *testing.T) {
	m := manager(t, Settings{Mode: Gaming, UploadMbps: 10, DownloadMbps: 100, Adaptive: true})
	now := m.sampleAt
	run := func(busy, ok bool) {
		now = now.Add(900 * time.Millisecond)
		if busy {
			m.addBytes(false, 1000000)
		}
		m.ObservePaths(m.MeasurementEpoch(), now, [2]PathSample{{"1.1.1.1", 20 * time.Millisecond, ok, !ok}, {"8.8.8.8", 40 * time.Millisecond, ok, !ok}})
	}
	for range 5 {
		run(true, false)
	}
	if m.Snapshot().UploadCeilingMbps != 10 {
		t.Fatal("timeouts without healthy baselines invented capacity")
	}
	for range 6 {
		run(false, true)
	}
	for range 4 {
		run(false, false)
	}
	if m.Snapshot().UploadCeilingMbps != 10 {
		t.Fatal("idle outage reduced bandwidth")
	}
	for range 6 {
		run(false, true)
	}
	for range 3 {
		run(true, false)
	}
	if s := m.Snapshot(); s.UploadCeilingMbps >= 10 || s.DownloadCeilingMbps != 100 || s.QueryRTTMs != nil || s.ProbeLossPercent == nil {
		t.Fatal("loaded timeout backoff or truthful missing RTT failed", s)
	}
}
