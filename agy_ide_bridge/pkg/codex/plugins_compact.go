package codex

import (
	"context"
	"encoding/json"
	"strings"
	"time"
)

// The Codex catalog can include thousands of entries and embedded images.
type catalogInterface struct {
	DisplayName      string `json:"displayName,omitempty"`
	ShortDescription string `json:"shortDescription,omitempty"`
	LongDescription  string `json:"longDescription,omitempty"`
	Category         string `json:"category,omitempty"`
}
type catalogPlugin struct {
	ID           string           `json:"id"`
	Name         string           `json:"name"`
	Version      string           `json:"version,omitempty"`
	LocalVersion string           `json:"localVersion,omitempty"`
	Installed    bool             `json:"installed"`
	Enabled      bool             `json:"enabled"`
	Interface    catalogInterface `json:"interface"`
}
type catalogMarket struct {
	Name      string           `json:"name"`
	Path      string           `json:"path,omitempty"`
	Interface catalogInterface `json:"interface"`
	Plugins   []catalogPlugin  `json:"plugins"`
}

type pluginCatalogSnapshot struct {
	Marketplaces []catalogMarket `json:"marketplaces"`
	Errors       json.RawMessage `json:"marketplaceLoadErrors"`
}

func compactPluginCatalog(raw json.RawMessage, query string, limit int) (json.RawMessage, error) {
	var data pluginCatalogSnapshot
	if err := json.Unmarshal(raw, &data); err != nil {
		return nil, err
	}
	return data.page(query, limit)
}

func (data *pluginCatalogSnapshot) page(query string, limit int) (json.RawMessage, error) {
	markets := make([]catalogMarket, len(data.Marketplaces))
	copy(markets, data.Marketplaces)
	if limit < 1 {
		limit = 150
	}
	if limit > 3000 {
		limit = 3000
	}
	query = strings.ToLower(strings.TrimSpace(query))
	total, matched, sent, installed := 0, 0, 0, 0
	for i := range markets {
		market := &markets[i]
		filtered := make([]catalogPlugin, 0)
		for _, p := range market.Plugins {
			total++
			if p.Installed {
				installed++
				filtered = append(filtered, p)
				continue
			}
			text := strings.ToLower(strings.Join([]string{p.Name, p.Interface.DisplayName, p.Interface.ShortDescription, p.Interface.LongDescription, p.Interface.Category, market.Name}, "\n"))
			if query != "" && !strings.Contains(text, query) {
				continue
			}
			matched++
			if sent < limit {
				filtered = append(filtered, p)
				sent++
			}
		}
		market.Plugins = filtered
	}
	result := struct {
		Marketplaces []catalogMarket `json:"marketplaces"`
		Errors       json.RawMessage `json:"marketplaceLoadErrors"`
		Catalog      struct {
			Total     int `json:"total"`
			Installed int `json:"installed"`
			Matched   int `json:"matched"`
			Sent      int `json:"sent"`
		} `json:"antigemCatalog"`
	}{Marketplaces: markets, Errors: data.Errors}
	if len(result.Errors) == 0 {
		result.Errors = json.RawMessage("[]")
	}
	result.Catalog.Total, result.Catalog.Installed, result.Catalog.Matched, result.Catalog.Sent = total, installed, matched, sent
	out, err := json.Marshal(result)
	return out, err
}

// Cache the projected catalog briefly so typing a search does not repeatedly fetch
// and decode the full app-server response. Mutations invalidate it in handleRPC.
func (m *Manager) pluginCatalog(ctx context.Context, params json.RawMessage, query string, limit int) (json.RawMessage, error) {
	m.pluginCatalogMu.Lock()
	defer m.pluginCatalogMu.Unlock()
	if m.pluginCatalogCache == nil || time.Since(m.pluginCatalogAt) > 30*time.Second {
		raw, err := m.Call(ctx, "plugin/list", params)
		if err != nil {
			return nil, err
		}
		var snapshot pluginCatalogSnapshot
		if err := json.Unmarshal(raw, &snapshot); err != nil {
			return nil, err
		}
		m.pluginCatalogCache = &snapshot
		m.pluginCatalogAt = time.Now()
	}
	return m.pluginCatalogCache.page(query, limit)
}
