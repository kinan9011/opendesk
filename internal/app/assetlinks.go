package app

import (
	"encoding/json"
	"net/http"

	"github.com/go-chi/chi/v5"

	"github.com/useopendesk/opendesk/internal/config"
)

// mountAssetLinks serves /.well-known/assetlinks.json, the Digital Asset Links statement that
// ties the Android app to this host for App Links and passkeys. It names only the package and
// signing certificate fingerprints the operator configured (ANDROID_APP_PACKAGE and
// ANDROID_APP_FINGERPRINTS); without both there is nothing to state and the path is not served.
func mountAssetLinks(r chi.Router, cfg *config.Config) {
	if cfg.AndroidAppPackage == "" || len(cfg.AndroidAppFingerprints) == 0 {
		return
	}
	body, err := json.Marshal(assetLinks(cfg.AndroidAppPackage, cfg.AndroidAppFingerprints))
	if err != nil {
		return
	}
	body = append(body, '\n')
	r.Get("/.well-known/assetlinks.json", func(w http.ResponseWriter, _ *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		w.Header().Set("X-Content-Type-Options", "nosniff")
		w.Header().Set("Cache-Control", "public, max-age=3600")
		_, _ = w.Write(body)
	})
}

type assetLinkStatement struct {
	Relation []string        `json:"relation"`
	Target   assetLinkTarget `json:"target"`
}

type assetLinkTarget struct {
	Namespace    string   `json:"namespace"`
	PackageName  string   `json:"package_name"`
	Fingerprints []string `json:"sha256_cert_fingerprints"`
}

func assetLinks(pkg string, fingerprints []string) []assetLinkStatement {
	return []assetLinkStatement{{
		Relation: []string{"delegate_permission/common.handle_all_urls", "delegate_permission/common.get_login_creds"},
		Target:   assetLinkTarget{Namespace: "android_app", PackageName: pkg, Fingerprints: fingerprints},
	}}
}
