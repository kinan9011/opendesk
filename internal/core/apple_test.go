package core

import (
	"context"
	stdcrypto "crypto"
	"crypto/rand"
	"crypto/rsa"
	"crypto/sha256"
	"encoding/hex"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/coreos/go-oidc/v3/oidc"
	"github.com/danielgtaylor/huma/v2"
	"github.com/danielgtaylor/huma/v2/adapters/humachi"
	"github.com/go-chi/chi/v5"
	"github.com/golang-jwt/jwt/v5"

	"github.com/useopendesk/opendesk/internal/crypto"
)

const (
	testAppleBundle = "de.swovo.opendesk"
	testAppleNonce  = "k3J8x0Qm_P-d2wZr7TnLb9Vs"
)

// appleSigner stands in for Apple: it signs identity tokens with a key the verifier trusts.
type appleSigner struct{ key *rsa.PrivateKey }

func newAppleSigner(t *testing.T) *appleSigner {
	t.Helper()
	key, err := rsa.GenerateKey(rand.Reader, 2048)
	if err != nil {
		t.Fatal(err)
	}
	return &appleSigner{key: key}
}

func (a *appleSigner) verifier() *oidc.IDTokenVerifier {
	return oidc.NewVerifier(appleIssuer, &oidc.StaticKeySet{PublicKeys: []stdcrypto.PublicKey{&a.key.PublicKey}},
		&oidc.Config{SkipClientIDCheck: true})
}

func appleNonceHash(nonce string) string {
	sum := sha256.Sum256([]byte(nonce))
	return hex.EncodeToString(sum[:])
}

// token signs an identity token; edit changes the claims first.
func (a *appleSigner) token(t *testing.T, edit func(jwt.MapClaims)) string {
	t.Helper()
	claims := jwt.MapClaims{"iss": appleIssuer, "aud": testAppleBundle, "sub": "001234.abcdef.0001",
		"iat": time.Now().Unix(), "exp": time.Now().Add(10 * time.Minute).Unix(),
		"nonce": appleNonceHash(testAppleNonce), "email": "person@example.com", "email_verified": "true"}
	if edit != nil {
		edit(claims)
	}
	raw, err := jwt.NewWithClaims(jwt.SigningMethodRS256, claims).SignedString(a.key)
	if err != nil {
		t.Fatal(err)
	}
	return raw
}

func appleProviders(a *appleSigner) *oauthProviders {
	return &oauthProviders{apple: a.verifier()}
}

func TestAppleIdentityAcceptsAGoodToken(t *testing.T) {
	a := newAppleSigner(t)
	id, err := appleProviders(a).appleIdentity(context.Background(), []string{"other.app", testAppleBundle}, a.token(t, nil), testAppleNonce)
	if err != nil {
		t.Fatal(err)
	}
	if id.Provider != "apple" || id.Issuer != appleIssuer || id.Subject != "001234.abcdef.0001" ||
		id.Email != "person@example.com" || !id.EmailVerified {
		t.Fatalf("identity = %+v", id)
	}
}

func TestAppleIdentityRefusesWhatApplePromisedNothingAbout(t *testing.T) {
	a := newAppleSigner(t)
	other := newAppleSigner(t)
	for name, tc := range map[string]struct {
		token string
		nonce string
	}{
		"another app's token":        {a.token(t, func(c jwt.MapClaims) { c["aud"] = "com.someone.else" }), testAppleNonce},
		"a nonce from elsewhere":     {a.token(t, nil), "AAAAAAAAAAAAAAAAAAAAAAAA"},
		"a token without a nonce":    {a.token(t, func(c jwt.MapClaims) { delete(c, "nonce") }), testAppleNonce},
		"the nonce itself":           {a.token(t, func(c jwt.MapClaims) { c["nonce"] = testAppleNonce }), testAppleNonce},
		"a token that has expired":   {a.token(t, func(c jwt.MapClaims) { c["exp"] = time.Now().Add(-time.Minute).Unix() }), testAppleNonce},
		"another issuer":             {a.token(t, func(c jwt.MapClaims) { c["iss"] = "https://accounts.google.com" }), testAppleNonce},
		"no subject":                 {a.token(t, func(c jwt.MapClaims) { c["sub"] = "" }), testAppleNonce},
		"a token Apple did not sign": {other.token(t, nil), testAppleNonce},
		"a short nonce":              {a.token(t, nil), "short"},
		"garbage":                    {"not.a.token", testAppleNonce},
	} {
		if _, err := appleProviders(a).appleIdentity(context.Background(), []string{testAppleBundle}, tc.token, tc.nonce); err == nil {
			t.Errorf("%s: accepted", name)
		}
	}
}

// appleServer mounts POST /v1/auth/apple on the test database's service, trusting a's key.
func appleServer(t *testing.T, e *testEnv, a *appleSigner) *testEnv {
	t.Helper()
	e.d.Cfg.AppleSignInClientIDs = []string{testAppleBundle}
	e.s.oauth.apple = a.verifier()
	r := chi.NewRouter()
	e.s.registerApple(humachi.New(r, huma.DefaultConfig("test", "0")))
	srv := httptest.NewServer(r)
	t.Cleanup(srv.Close)
	e2 := *e
	e2.srv = srv
	return &e2
}

func TestAppleSignInCreatesThenReusesTheAccount(t *testing.T) {
	e := newEnv(t)
	a := newAppleSigner(t)
	s := appleServer(t, e, a)
	email := uniqueEmail(t, "apple")
	sub := "apple-" + crypto.RandomString(10)
	token := a.token(t, func(c jwt.MapClaims) { c["email"], c["sub"] = email, sub })

	first := s.client().do("POST", "/v1/auth/apple", map[string]any{"id_token": token, "nonce": testAppleNonce, "name": "Ada Lovelace"}, iosHeader...)
	if first.Status != 200 || first.str("access_token") == "" || first.str("refresh_token") == "" {
		t.Fatalf("first sign-in: %d %s", first.Status, first.Raw)
	}
	var name string
	if err := e.d.DB.Pool.QueryRow(context.Background(), `SELECT u.name FROM users u JOIN identities i ON i.user_id = u.id
		WHERE i.issuer = $1 AND i.subject = $2 AND u.email = $3`, appleIssuer, sub, email).Scan(&name); err != nil || name != "Ada Lovelace" {
		t.Fatalf("account = %q, %v", name, err)
	}

	// The same Apple account signs in again, to the same person; the name sent now is ignored.
	again := s.client().do("POST", "/v1/auth/apple", map[string]any{"id_token": token, "nonce": testAppleNonce, "name": "Someone Else"}, iosHeader...)
	if again.Status != 200 || again.str("access_token") == "" {
		t.Fatalf("second sign-in: %d %s", again.Status, again.Raw)
	}
	var users int
	if err := e.d.DB.Pool.QueryRow(context.Background(), `SELECT count(*) FROM users WHERE email = $1`, email).Scan(&users); err != nil || users != 1 {
		t.Fatalf("users = %d, %v", users, err)
	}
}

func TestAppleSignInNeedsThePasswordOfAnExistingAccount(t *testing.T) {
	e := newEnv(t)
	a := newAppleSigner(t)
	s := appleServer(t, e, a)
	_, email := e.signup("hasapple")
	token := a.token(t, func(c jwt.MapClaims) { c["email"], c["sub"] = email, "apple-"+crypto.RandomString(10) })

	r := s.client().do("POST", "/v1/auth/apple", map[string]any{"id_token": token, "nonce": testAppleNonce}, iosHeader...)
	if r.Status != 200 || r.Body["link_required"] != true || r.str("link_token") == "" || r.str("access_token") != "" {
		t.Fatalf("expected a link step, got %d %s", r.Status, r.Raw)
	}
}

func TestAppleSignInRefusesWhatIsNotAppleVerified(t *testing.T) {
	e := newEnv(t)
	a := newAppleSigner(t)
	s := appleServer(t, e, a)
	fresh := func(edit func(jwt.MapClaims)) string {
		return a.token(t, func(c jwt.MapClaims) {
			c["email"], c["sub"] = uniqueEmail(t, "unverified"), "apple-"+crypto.RandomString(10)
			edit(c)
		})
	}
	cases := map[string]struct {
		token  string
		nonce  string
		status int
		code   string
	}{
		"an unverified address": {fresh(func(c jwt.MapClaims) { c["email_verified"] = "false" }), testAppleNonce, 403, "email_unverified"},
		"another app's token":   {fresh(func(c jwt.MapClaims) { c["aud"] = "com.someone.else" }), testAppleNonce, 401, "invalid_token"},
		"a wrong nonce":         {fresh(func(c jwt.MapClaims) {}), "AAAAAAAAAAAAAAAAAAAAAAAA", 401, "invalid_token"},
	}
	for name, tc := range cases {
		r := s.client().do("POST", "/v1/auth/apple", map[string]any{"id_token": tc.token, "nonce": tc.nonce}, iosHeader...)
		if r.Status != tc.status || !strings.Contains(string(r.Raw), tc.code) {
			t.Errorf("%s: %d %s", name, r.Status, r.Raw)
		}
	}

	// Off unless a bundle id is configured.
	e.d.Cfg.AppleSignInClientIDs = nil
	if r := s.client().do("POST", "/v1/auth/apple", map[string]any{"id_token": a.token(t, nil), "nonce": testAppleNonce}, iosHeader...); r.Status != 404 {
		t.Errorf("off: %d %s", r.Status, r.Raw)
	}
}
