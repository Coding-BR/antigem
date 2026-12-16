package codex

import (
	"os"
	"path/filepath"
	"testing"
)

func TestAccountProfilesKeepHomesSeparate(t *testing.T) {
	t.Setenv("CODEX_HOME", "")
	home := t.TempDir()
	m := NewManager(home, home, "")
	legacy := filepath.Join(home, ".codex")
	if m.codexHome() != legacy {
		t.Fatal("default home changed")
	}
	if err := os.MkdirAll(legacy, 0700); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(legacy, "auth.json"), []byte("original"), 0600); err != nil {
		t.Fatal(err)
	}
	p, err := m.createProfile("Trabalho")
	if err != nil {
		t.Fatal(err)
	}
	if err = m.activateProfile(p.ID); err != nil {
		t.Fatal(err)
	}
	other := m.codexHome()
	if other == legacy || other != m.profileDir(p.ID) {
		t.Fatal("profile home not isolated")
	}
	if _, err := os.Stat(filepath.Join(other, "auth.json")); !os.IsNotExist(err) {
		t.Fatal("new profile inherited credentials")
	}
	again := NewManager(home, home, "")
	if again.codexHome() != other {
		t.Fatal("active profile did not persist")
	}
	if err = again.activateProfile("default"); err != nil {
		t.Fatal(err)
	}
	raw, err := os.ReadFile(filepath.Join(again.codexHome(), "auth.json"))
	if err != nil || string(raw) != "original" {
		t.Fatal("original credentials changed")
	}
	if err = again.activateProfile("../escape"); err == nil {
		t.Fatal("accepted invalid profile")
	}
}

func TestCorruptAccountProfilesFailClosed(t *testing.T) {
	home := t.TempDir()
	m := NewManager(home, home, "")
	if err := os.WriteFile(m.profilesFile(), []byte("{"), 0600); err != nil {
		t.Fatal(err)
	}
	if m.profileError() == nil {
		t.Fatal("corrupt profiles accepted")
	}
}
