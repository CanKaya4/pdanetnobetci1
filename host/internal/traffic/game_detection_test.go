package traffic

import (
	"testing"
	"time"
)

func TestAutoRecognizesLeagueMatchButNotLaunchers(t *testing.T) {
	m := manager(t, Settings{Mode: Auto})
	names := []string{"LeagueClient.exe", "LeagueClientUx.exe", "RiotClientServices.exe", "vgc.exe"}
	m.SetGames(DetectGames(names))
	if got := m.Snapshot(); got.Active != Daily || len(got.Games) != 0 {
		t.Fatalf("launcher or anti-cheat triggered the game profile: %+v", got)
	}
	m.SetGames(DetectGames(append(names, "League of Legends.exe", "LEAGUE OF LEGENDS.EXE")))
	got := m.Snapshot()
	if got.Active != Gaming || len(got.Games) != 1 || got.Games[0] != "League of Legends" {
		t.Fatalf("League match did not trigger Auto Gaming once: %+v", got)
	}
	if got.GameFocusActive || m.focusClass(packet(1, 7000, 1500), false, Bulk) != Bulk {
		t.Fatal("process name was treated as verified packet ownership")
	}
}

func TestValorantBootstrapNeverActivatesCalibratedGameLimits(t *testing.T) {
	m := manager(t, Settings{Mode: Auto, Adaptive: true, Focus: &FocusSettings{
		Enabled: true, BackgroundMbps: 2, GameUploadMbps: 8, GameDownloadMbps: 50,
	}})
	launchers := []string{"RiotClientServices.exe", "RiotClientUx.exe", "VALORANT.exe", "vgc.exe"}
	check := func(names []string, mode Mode, up, down float64) {
		t.Helper()
		m.SetGames(DetectGames(names))
		s := m.Snapshot()
		if s.Active != mode || s.UploadCeilingMbps != up || s.DownloadCeilingMbps != down {
			t.Fatalf("wrong Valorant launcher/match policy: active=%s caps=%v/%v", s.Active, s.UploadCeilingMbps, s.DownloadCeilingMbps)
		}
	}
	check(launchers, Daily, 0, 0)
	check(append(append([]string{}, launchers...), "VALORANT-Win64-Shipping.exe"), Gaming, 8, 50)
	check(launchers, Daily, 0, 0)
}

func TestVerifiedFocusIsActiveInAutoAndGamingOnly(t *testing.T) {
	m, owners := focusFixture(t)
	m.PacketQueue(false) // Expose packet focus readiness in the snapshot.
	game := packet(1, 7000, 1500)
	background := packet(1, 7001, 1500)
	ownPacket(owners, game, 42)
	ownPacket(owners, background, 43)
	for _, mode := range []Mode{Auto, Gaming, Streaming, Daily, Maximum, Auto} {
		s := m.Settings()
		s.Mode = mode
		if err := m.Configure(s); err != nil {
			t.Fatal(err)
		}
		wantFocus := mode == Auto || mode == Gaming
		wantActive := mode
		if mode == Auto {
			wantActive = Gaming
		}
		got := m.Snapshot()
		if got.Active != wantActive || got.GameFocusActive != wantFocus ||
			(m.focusClass(game, false, Bulk) == Game) != wantFocus ||
			(m.focusClass(background, false, Bulk) == Background) != wantFocus ||
			(m.backgroundRate(false) > 0) != wantFocus {
			t.Fatalf("wrong focus or background pacing in %s: %+v", mode, got)
		}
	}
}

func TestAmbiguousUDPBindCannotReceiveGamePriority(t *testing.T) {
	m, fixture := focusFixture(t)
	p := packet(1, 7000, 1500)
	key, ok := focusPacketKey(p, false)
	if !ok || key.Protocol != 17 {
		t.Fatal("expected a UDP packet")
	}
	key.Remote = [4]byte{}
	key.RemotePort = 0
	wildcard := key
	wildcard.Local = [4]byte{}
	for _, c := range []struct {
		name   string
		owners map[ownerKey]uint32
		want   Class
	}{
		{"game wildcard only", map[ownerKey]uint32{wildcard: 42}, Game},
		{"same owner for both binds", map[ownerKey]uint32{key: 42, wildcard: 42}, Game},
		{"conflicting owner", map[ownerKey]uint32{key: 42, wildcard: 43}, Bulk},
		{"ambiguous exact", map[ownerKey]uint32{key: 0, wildcard: 42}, Bulk},
		{"ambiguous wildcard", map[ownerKey]uint32{key: 42, wildcard: 0}, Bulk},
	} {
		t.Run(c.name, func(t *testing.T) {
			o := *fixture
			o.At, o.Owners = time.Now(), c.owners
			m.focus.owners.Store(&o)
			if got := m.focusClass(p, false, Bulk); got != c.want {
				t.Fatalf("got class %v, want %v", got, c.want)
			}
		})
	}
}
