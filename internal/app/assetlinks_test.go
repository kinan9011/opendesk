package app

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"github.com/go-chi/chi/v5"

	"github.com/useopendesk/opendesk/internal/config"
)

const testFingerprint = "14:6D:E9:83:C5:73:06:50:D8:EE:B9:95:2F:34:FC:64:16:A0:83:42:E6:1D:BE:A8:8A:04:96:B2:3F:CF:44:E5"

func assetLinksRouter(cfg *config.Config) http.Handler {
	r := chi.NewRouter()
	mountAssetLinks(r, cfg)
	return r
}

// TestAssetLinks: the Android app is associated with the host only through what the operator
// configured; the answer is JSON, cacheable and read-only.
func TestAssetLinks(t *testing.T) {
	h := assetLinksRouter(&config.Config{AndroidAppPackage: "de.swovo.opendesk", AndroidAppFingerprints: []string{testFingerprint}})
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/.well-known/assetlinks.json", nil))
	if rec.Code != 200 || rec.Header().Get("Content-Type") != "application/json" ||
		rec.Header().Get("Cache-Control") != "public, max-age=3600" || rec.Header().Get("X-Content-Type-Options") != "nosniff" {
		t.Fatalf("%d %v", rec.Code, rec.Header())
	}
	var got []struct {
		Relation []string `json:"relation"`
		Target   struct {
			Namespace    string   `json:"namespace"`
			PackageName  string   `json:"package_name"`
			Fingerprints []string `json:"sha256_cert_fingerprints"`
		} `json:"target"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &got); err != nil || len(got) != 1 {
		t.Fatalf("body: %v %s", err, rec.Body)
	}
	g := got[0]
	if g.Target.Namespace != "android_app" || g.Target.PackageName != "de.swovo.opendesk" ||
		len(g.Target.Fingerprints) != 1 || g.Target.Fingerprints[0] != testFingerprint {
		t.Fatalf("target: %+v", g.Target)
	}
	if strings.Join(g.Relation, ",") != "delegate_permission/common.handle_all_urls,delegate_permission/common.get_login_creds" {
		t.Fatalf("relations: %v", g.Relation)
	}
}

func TestAssetLinksNotConfigured(t *testing.T) {
	for name, cfg := range map[string]*config.Config{
		"nothing":           {},
		"package only":      {AndroidAppPackage: "de.swovo.opendesk"},
		"fingerprints only": {AndroidAppFingerprints: []string{testFingerprint}},
	} {
		rec := httptest.NewRecorder()
		assetLinksRouter(cfg).ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/.well-known/assetlinks.json", nil))
		if rec.Code != 404 {
			t.Errorf("%s: status %d, want 404", name, rec.Code)
		}
	}
}

func TestAssetLinksReadOnly(t *testing.T) {
	h := assetLinksRouter(&config.Config{AndroidAppPackage: "de.swovo.opendesk", AndroidAppFingerprints: []string{testFingerprint}})
	for _, m := range []string{http.MethodPost, http.MethodPut, http.MethodPatch, http.MethodDelete} {
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, httptest.NewRequest(m, "/.well-known/assetlinks.json", strings.NewReader("{}")))
		if rec.Code != 405 && rec.Code != 404 {
			t.Errorf("%s answered %d", m, rec.Code)
		}
	}
}
