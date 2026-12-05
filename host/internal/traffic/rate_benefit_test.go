package traffic

import (
	"testing"
	"time"
)

func TestUnhelpfulPacingIsReleasedUntilPathsRecover(t *testing.T) {
	m := manager(t, Settings{Mode: Auto, Adaptive: true})
	now := m.sampleAt
	// Keep a substantial healthy history so this tests pacing benefit, rather
	// than the separate baseline-aging policy after a long route change.
	for range 160 {
		now = now.Add(250 * time.Millisecond)
		pathRound(m, now, 0)
	}
	for range 3 {
		now = now.Add(250 * time.Millisecond)
		m.addBytes(false, 312500)
		pathRound(m, now, 100*time.Millisecond)
	}
	if m.snapshotAt(now).UploadCeilingMbps <= 0 {
		t.Fatal("fixture did not arm protection")
	}
	for i := range 120 {
		now = now.Add(250 * time.Millisecond)
		m.addBytes(false, 250000)
		pathRound(m, now, 100*time.Millisecond)
		if i >= 15 && m.snapshotAt(now).UploadCeilingMbps != 0 {
			t.Fatal("unhelpful pacing remained active")
		}
	}
	if s := m.snapshotAt(now); s.UploadCeilingMbps != 0 || s.AdaptiveState != "priority-only" {
		t.Fatal("persistent delay caused repeated ineffective restrictions", s)
	}
	for range 10 {
		now = now.Add(250 * time.Millisecond)
		pathRound(m, now, 0)
	}
	if m.snapshotAt(now).AdaptiveState != "monitoring" {
		t.Fatal("healthy paths did not rearm future congestion protection")
	}
}

func TestHelpfulPacingStaysBoundedAndReleasesWhenStale(t *testing.T) {
	m, now, initial := congestedGuard(t, Auto, 0)
	for range 18 {
		now = now.Add(250 * time.Millisecond)
		m.addBytes(false, 250000)
		pathRound(m, now, 40*time.Millisecond)
	}
	if s := m.snapshotAt(now); s.UploadCeilingMbps != initial || s.AdaptiveState != "protecting" {
		t.Fatal("material delay relief did not keep the bounded guard", s)
	}
	if m.snapshotAt(now.Add(8*time.Second)).UploadCeilingMbps != 0 {
		t.Fatal("helpful pacing survived loss of measurement authority")
	}
}
