package traffic

import (
	"sort"
	"strings"
)

// Names select the Auto profile only. Packet priority still requires a verified
// process identity and an unambiguous socket owner from the Windows tables.
// VALORANT.exe is a bootstrap executable. Only its real shipping process may
// activate the calibrated limits; a launcher left open must not slow updates.
var gameExecutables = map[string]string{
	"league of legends.exe":       "League of Legends",
	"valorant-win64-shipping.exe": "Valorant",
	"project8.exe":                "Deadlock",
	"genshinimpact.exe":           "Genshin Impact",
	"yuanshen.exe":                "Genshin Impact",
}

func DetectGames(names []string) []string {
	seen := map[string]bool{}
	out := []string{}
	for _, name := range names {
		if game, ok := gameExecutables[strings.ToLower(name)]; ok && !seen[game] {
			seen[game] = true
			out = append(out, game)
		}
	}
	sort.Strings(out)
	return out
}
