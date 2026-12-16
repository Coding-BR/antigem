package codex

import (
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"strings"
)

type accountProfile struct {
	ID    string `json:"id"`
	Label string `json:"label"`
}
type accountProfiles struct {
	Active   string           `json:"active"`
	Profiles []accountProfile `json:"profiles"`
}

var profileIDPattern = regexp.MustCompile(`^[0-9a-f]{32}$`)

func (m *Manager) profilesFile() string {
	return filepath.Join(m.HomeDir, ".antigem-codex-profiles.json")
}
func (m *Manager) profileDir(id string) string {
	return filepath.Join(m.HomeDir, ".antigem-codex-profiles", id)
}

// The original Codex home remains the default profile. New profiles have independent homes
// so a login or token refresh never overwrites another account's credentials.
func (m *Manager) loadProfilesLocked() {
	if m.profilesLoaded {
		return
	}
	m.profilesLoaded = true
	m.profiles = accountProfiles{Active: "default", Profiles: []accountProfile{{ID: "default", Label: "Principal"}}}
	raw, err := os.ReadFile(m.profilesFile())
	if os.IsNotExist(err) {
		return
	}
	if err != nil {
		m.profilesErr = err
		return
	}
	var p accountProfiles
	if err = json.Unmarshal(raw, &p); err != nil {
		m.profilesErr = err
		return
	}
	seen := map[string]bool{}
	for _, item := range p.Profiles {
		if (item.ID != "default" && !profileIDPattern.MatchString(item.ID)) || seen[item.ID] {
			m.profilesErr = fmt.Errorf("invalid Codex account profiles")
			return
		}
		seen[item.ID] = true
	}
	if !seen["default"] || !seen[p.Active] {
		m.profilesErr = fmt.Errorf("invalid active Codex account")
		return
	}
	m.profiles = p
}
func (m *Manager) activeProfileHome() string {
	m.profilesMu.Lock()
	defer m.profilesMu.Unlock()
	m.loadProfilesLocked()
	if m.profilesErr == nil && m.profiles.Active != "default" {
		return m.profileDir(m.profiles.Active)
	}
	return ""
}
func (m *Manager) profileError() error {
	m.profilesMu.Lock()
	defer m.profilesMu.Unlock()
	m.loadProfilesLocked()
	return m.profilesErr
}
func (m *Manager) profilesSnapshot() (accountProfiles, error) {
	m.profilesMu.Lock()
	defer m.profilesMu.Unlock()
	m.loadProfilesLocked()
	p := m.profiles
	p.Profiles = append([]accountProfile(nil), p.Profiles...)
	return p, m.profilesErr
}
func (m *Manager) createProfile(label string) (accountProfile, error) {
	label = strings.TrimSpace(label)
	if label == "" || len([]rune(label)) > 60 {
		return accountProfile{}, fmt.Errorf("informe um nome de até 60 caracteres")
	}
	m.profilesMu.Lock()
	defer m.profilesMu.Unlock()
	m.loadProfilesLocked()
	if m.profilesErr != nil {
		return accountProfile{}, m.profilesErr
	}
	var b [16]byte
	if _, err := rand.Read(b[:]); err != nil {
		return accountProfile{}, err
	}
	p := accountProfile{ID: hex.EncodeToString(b[:]), Label: label}
	dir := m.profileDir(p.ID)
	if err := os.MkdirAll(dir, 0700); err != nil {
		return accountProfile{}, err
	}
	if err := writePrivate(filepath.Join(dir, "config.toml"), []byte("cli_auth_credentials_store = \"file\"\n")); err != nil {
		return accountProfile{}, err
	}
	updated := m.profiles
	updated.Profiles = append(append([]accountProfile(nil), updated.Profiles...), p)
	if err := writePrivateJSON(m.profilesFile(), updated); err != nil {
		return accountProfile{}, err
	}
	m.profiles = updated
	return p, nil
}
func (m *Manager) activateProfile(id string) error {
	// Ensure cannot start another server while the old one is being stopped.
	m.profileLifecycle.Lock()
	m.profilesMu.Lock()
	m.loadProfilesLocked()
	if m.profilesErr != nil {
		err := m.profilesErr
		m.profilesMu.Unlock()
		m.profileLifecycle.Unlock()
		return err
	}
	found := false
	for _, p := range m.profiles.Profiles {
		if p.ID == id {
			found = true
			break
		}
	}
	if !found {
		m.profilesMu.Unlock()
		m.profileLifecycle.Unlock()
		return fmt.Errorf("perfil Codex desconhecido")
	}
	if m.profiles.Active == id {
		m.profilesMu.Unlock()
		m.profileLifecycle.Unlock()
		return nil
	}
	m.profilesMu.Unlock()
	m.Stop()
	m.profilesMu.Lock()
	updated := m.profiles
	updated.Active = id
	err := writePrivateJSON(m.profilesFile(), updated)
	if err == nil {
		m.profiles = updated
	}
	m.profilesMu.Unlock()
	m.profileLifecycle.Unlock()
	if err == nil {
		m.provMu.Lock()
		m.provCache = nil
		m.catalogFresh = map[string]bool{}
		m.threadProv = map[string]string{}
		m.provMu.Unlock()
		m.pluginCatalogMu.Lock()
		m.pluginCatalogCache = nil
		m.pluginCatalogMu.Unlock()
	}
	return err
}
func (m *Manager) handleProfiles(w http.ResponseWriter, r *http.Request, path string) {
	var err error
	var created string
	switch {
	case path == "/profiles" && r.Method == http.MethodGet:
	case path == "/profiles" && r.Method == http.MethodPost:
		var req struct {
			Label string `json:"label"`
		}
		if e := json.NewDecoder(http.MaxBytesReader(w, r.Body, 4096)).Decode(&req); e != nil {
			err = e
		} else {
			var profile accountProfile
			profile, err = m.createProfile(req.Label)
			created = profile.ID
		}
	case path == "/profiles/activate" && r.Method == http.MethodPost:
		var req struct {
			ID string `json:"id"`
		}
		if e := json.NewDecoder(http.MaxBytesReader(w, r.Body, 4096)).Decode(&req); e != nil {
			err = e
		} else {
			err = m.activateProfile(req.ID)
		}
	default:
		writeJSON(w, http.StatusNotFound, map[string]interface{}{"success": false, "error": "unknown profile endpoint"})
		return
	}
	if err != nil {
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": err.Error()})
		return
	}
	p, err := m.profilesSnapshot()
	if err != nil {
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": err.Error()})
		return
	}
	writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "result": p, "created": created})
}
