package codex

import (
	"encoding/json"
	"strings"
	"testing"
)

func TestCompactPluginCatalog(t *testing.T) {
	raw := json.RawMessage(`{"marketplaces":[{"name":"market","plugins":[{"id":"a","name":"alpha","installed":true},{"id":"b","name":"beta","interface":{"displayName":"Beta","logo":"large"}},{"id":"c","name":"gamma"}]}],"marketplaceLoadErrors":[]}`)
	out, err := compactPluginCatalog(raw, "beta", 1)
	if err != nil {
		t.Fatal(err)
	}
	s := string(out)
	for _, want := range []string{`"id":"a"`, `"id":"b"`, `"matched":1`, `"total":3`} {
		if !strings.Contains(s, want) {
			t.Fatalf("missing %s: %s", want, s)
		}
	}
	for _, unwanted := range []string{"large", `"id":"c"`} {
		if strings.Contains(s, unwanted) {
			t.Fatalf("unexpected %s", unwanted)
		}
	}
}
