package core

import (
	"net/http"
	"net/http/httptest"
	"testing"

	"github.com/useopendesk/opendesk/internal/config"
	"github.com/useopendesk/opendesk/internal/deps"
)

// TestReadReqInfoNativeClients: a request is native only when OD-Client names a native app
// (ios/ or android/ followed by a version) and it has no Origin header. Browsers always send
// Origin on POST, so a page can never obtain a refresh token in a body.
func TestReadReqInfoNativeClients(t *testing.T) {
	s := &svc{d: &deps.Deps{Cfg: &config.Config{}}}
	cases := []struct {
		name       string
		client     string
		origin     string
		ua         string
		wantClient string
		wantNative bool
	}{
		{"ios native", "ios/1.0", "", "", "ios", true},
		{"android native", "android/1.0.3", "", "", "android", true},
		{"android with origin is a browser", "android/1.0", "https://evil.example", "", "web", false},
		{"ios with origin is a browser", "ios/1.0", "https://evil.example", "", "web", false},
		{"android without slash", "android", "", "", "web", false},
		{"lookalike prefix", "androidx/1", "", "", "web", false},
		{"uppercase prefix", "Android/1", "", "", "web", false},
		{"empty header", "", "", "", "web", false},
		{"desktop header", "desktop/1.2", "", "", "desktop", false},
		{"desktop user agent", "", "", "Mozilla opendesk-desktop/1.2", "desktop", false},
		{"android header with desktop user agent stays native android", "android/1", "", "opendesk-desktop/1", "android", true},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			r := httptest.NewRequest(http.MethodPost, "/v1/auth/login", nil)
			if c.client != "" {
				r.Header.Set(ClientHeader, c.client)
			}
			if c.origin != "" {
				r.Header.Set("Origin", c.origin)
			}
			if c.ua != "" {
				r.Header.Set("User-Agent", c.ua)
			}
			ri := s.readReqInfo(r)
			if ri.Client != c.wantClient || ri.Native != c.wantNative {
				t.Fatalf("client=%q native=%v, want client=%q native=%v", ri.Client, ri.Native, c.wantClient, c.wantNative)
			}
		})
	}
}
