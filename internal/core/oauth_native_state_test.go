package core

import (
	"bytes"
	"net/http"
	"net/http/httptest"
	"net/url"
	"strings"
	"testing"

	"github.com/go-chi/chi/v5"

	"github.com/useopendesk/opendesk/internal/auth"
	"github.com/useopendesk/opendesk/internal/config"
	"github.com/useopendesk/opendesk/internal/crypto"
	"github.com/useopendesk/opendesk/internal/deps"
	"github.com/useopendesk/opendesk/internal/httpx"
)

const (
	testChallenge   = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM" // RFC 7636 appendix B
	testClientState = "k3J8x0Qm_P-d2wZr7TnLb9Vs"
)

// A GitHub provider needs no network to start a sign-in, so the start and callback handlers
// run here without a database.
func nativeOAuthRouter(t *testing.T) (*svc, http.Handler) {
	t.Helper()
	cfg := &config.Config{APIURL: "https://api.example.test", AppURL: "https://app.example.test", GitHubClientID: "id", GitHubClientSecret: "secret"}
	box, err := crypto.NewBox(bytes.Repeat([]byte{1}, 32))
	if err != nil {
		t.Fatal(err)
	}
	s := &svc{d: &deps.Deps{Cfg: cfg, Box: box, Tokens: auth.NewTokens(bytes.Repeat([]byte{2}, 32)), Limiter: httpx.NewLimiter()}, oauth: newOAuthProviders(cfg)}
	r := chi.NewRouter()
	r.Get("/v1/auth/oauth/{provider}/start", s.oauthStart)
	r.Get("/v1/auth/oauth/{provider}/callback", s.oauthCallback)
	return s, r
}

func get(h http.Handler, target string) *httptest.ResponseRecorder {
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, target, nil))
	return rec
}

// startState runs a start and returns the signed state the provider is sent.
func startState(t *testing.T, h http.Handler, query url.Values) string {
	t.Helper()
	rec := get(h, "/v1/auth/oauth/github/start?"+query.Encode())
	if rec.Code != http.StatusFound {
		t.Fatalf("start: status %d", rec.Code)
	}
	loc, err := url.Parse(rec.Header().Get("Location"))
	if err != nil || loc.Host != "github.com" {
		t.Fatalf("start went to %q", rec.Header().Get("Location"))
	}
	state := loc.Query().Get("state")
	if state == "" {
		t.Fatal("no state sent to the provider")
	}
	return state
}

func nativeQuery(extra ...string) url.Values {
	q := url.Values{"client": {"native"}, "code_challenge": {testChallenge}}
	for i := 0; i+1 < len(extra); i += 2 {
		q.Set(extra[i], extra[i+1])
	}
	return q
}

func TestNativeOAuthStateRidesTheSignedState(t *testing.T) {
	s, h := nativeOAuthRouter(t)
	state := startState(t, h, nativeQuery("state", testClientState))
	c, err := s.d.Tokens.Verify(state, auth.PurposeOAuthState)
	if err != nil {
		t.Fatal(err)
	}
	if c.Data["client"] != "native" || c.Data["cs"] != testClientState {
		t.Fatalf("state data = %v", c.Data)
	}
}

func TestNativeOAuthCallbackEchoesTheClientState(t *testing.T) {
	_, h := nativeOAuthRouter(t)
	state := startState(t, h, nativeQuery("state", testClientState))
	rec := get(h, "/v1/auth/oauth/github/callback?error=access_denied&state="+url.QueryEscape(state))
	loc, err := url.Parse(rec.Header().Get("Location"))
	if err != nil || rec.Code != http.StatusFound {
		t.Fatalf("callback: %d %v", rec.Code, err)
	}
	if loc.Scheme != "opendesk" || loc.Host != "auth" || loc.Path != "/callback" {
		t.Fatalf("redirect = %s", loc)
	}
	if loc.Query().Get("error") != "access_denied" || loc.Query().Get("state") != testClientState {
		t.Fatalf("query = %v", loc.Query())
	}
}

func TestNativeOAuthWithoutAClientStateIsUnchanged(t *testing.T) {
	s, h := nativeOAuthRouter(t)
	state := startState(t, h, nativeQuery())
	c, err := s.d.Tokens.Verify(state, auth.PurposeOAuthState)
	if err != nil {
		t.Fatal(err)
	}
	if _, ok := c.Data["cs"]; ok {
		t.Fatal("a client that sent no state has none echoed")
	}
	rec := get(h, "/v1/auth/oauth/github/callback?error=access_denied&state="+url.QueryEscape(state))
	if got := rec.Header().Get("Location"); got != "opendesk://auth/callback?error=access_denied" {
		t.Fatalf("redirect = %q", got)
	}
}

func TestNativeOAuthRefusesAMalformedClientState(t *testing.T) {
	_, h := nativeOAuthRouter(t)
	for _, bad := range []string{"short", strings.Repeat("a", 129), "has space has space!", "semi;colon;semi;colon;"} {
		rec := get(h, "/v1/auth/oauth/github/start?"+nativeQuery("state", bad).Encode())
		got := rec.Header().Get("Location")
		if got != "opendesk://auth/callback?error=invalid_request" {
			t.Errorf("state %q: redirect = %q", bad, got)
		}
	}
}

func TestNativeOAuthNeedsTheChallengeStillAndEchoesStateOnTheRefusal(t *testing.T) {
	_, h := nativeOAuthRouter(t)
	rec := get(h, "/v1/auth/oauth/github/start?client=native&state="+testClientState)
	loc, _ := url.Parse(rec.Header().Get("Location"))
	if loc.Query().Get("error") != "invalid_request" || loc.Query().Get("state") != testClientState {
		t.Fatalf("redirect = %s", loc)
	}
}

// A browser's flow is byte-identical: a `state` parameter on its start is ignored, and its
// callback never carries one.
func TestWebOAuthIgnoresAClientState(t *testing.T) {
	s, h := nativeOAuthRouter(t)
	state := startState(t, h, url.Values{"state": {testClientState}})
	c, err := s.d.Tokens.Verify(state, auth.PurposeOAuthState)
	if err != nil {
		t.Fatal(err)
	}
	if _, ok := c.Data["cs"]; ok || c.Data["client"] == "native" {
		t.Fatalf("web state data = %v", c.Data)
	}
	rec := get(h, "/v1/auth/oauth/github/callback?error=access_denied&state="+url.QueryEscape(state))
	if got := rec.Header().Get("Location"); got != "https://app.example.test/auth/callback?error=access_denied" {
		t.Fatalf("redirect = %q", got)
	}
}

// A state the server did not sign never reaches the native app, with or without a client state.
func TestAForgedStateNeverReachesTheApp(t *testing.T) {
	_, h := nativeOAuthRouter(t)
	rec := get(h, "/v1/auth/oauth/github/callback?error=access_denied&state=forged")
	if got := rec.Header().Get("Location"); strings.HasPrefix(got, "opendesk://") {
		t.Fatalf("redirect = %q", got)
	}
}
