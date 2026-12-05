package traffic

import (
	"math"
	"testing"
	"time"
)

func TestAutomaticGameCalibrationNeverThrottlesLauncherOrUpdates(t *testing.T) {
	s := Settings{Mode: Auto, Adaptive: true, Focus: &FocusSettings{Enabled: true, BackgroundMbps: 2, GameUploadMbps: 8, GameDownloadMbps: 50}}
	m := manager(t, s)
	check := func(up, down float64) {
		t.Helper()
		v := m.Snapshot()
		if v.UploadCeilingMbps != up || v.DownloadCeilingMbps != down {
			t.Fatalf("wanted %v/%v got %+v", up, down, v)
		}
	}
	check(0, 0)
	now := m.sampleAt
	for i := 0; i < 8; i++ {
		now = now.Add(time.Second)
		m.addBytes(true, 10000000)
		rtt := 20 * time.Millisecond
		if i >= 5 {
			rtt = 200 * time.Millisecond
		}
		m.Observe(now, rtt, true)
	}
	check(0, 0)
	m.SetGames([]string{"League of Legends"})
	check(8, 50)
	m.mu.Lock()
	m.upRate = 6
	m.downRate = 32
	m.mu.Unlock()
	check(6, 32)
	m.SetGames(nil)
	check(0, 0)
	s.Mode = Gaming
	if err := m.Configure(s); err != nil {
		t.Fatal(err)
	}
	check(6, 32)
	s.Mode = Maximum
	if err := m.Configure(s); err != nil {
		t.Fatal(err)
	}
	check(0, 0)
	s.Mode = Auto
	s.UploadMbps = 2
	s.DownloadMbps = 10
	if err := m.Configure(s); err != nil {
		t.Fatal(err)
	}
	check(2, 10)
	m.SetGames([]string{"Valorant"})
	check(2, 10)
}
func TestGameCalibrationRejectsInvalidNumbers(t *testing.T) {
	for _, v := range []float64{-1, math.NaN(), math.Inf(1), 10001} {
		s := Settings{Mode: Auto, Focus: &FocusSettings{Enabled: true, BackgroundMbps: 2, GameUploadMbps: v}}
		if s.Validate() == nil {
			t.Fatal("invalid game-only limit accepted", v)
		}
	}
}
