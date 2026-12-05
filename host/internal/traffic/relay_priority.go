package traffic

import "time"

func (m *Manager) relayClass(key ownerKey, base Class) Class {
	_, owners, active := m.focusState(time.Now())
	if !active {
		return base
	}
	pid := owners.socketOwner(key)
	if pid == 0 {
		return base
	}
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.settings.Mode != Auto && m.settings.Mode != Gaming {
		return base
	}
	if owners.Games[pid] {
		return Game
	}
	if base == Interactive {
		return base
	}
	return Background
}
