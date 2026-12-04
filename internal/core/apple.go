package core

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"fmt"
	"net/http"
	"regexp"
	"slices"

	"github.com/coreos/go-oidc/v3/oidc"
	"github.com/danielgtaylor/huma/v2"

	"github.com/useopendesk/opendesk/internal/db"
	"github.com/useopendesk/opendesk/internal/httpx"
)

// Sign in with Apple from the iPhone app (contracts/native.md "Sign in with Apple"). The app
// asks Apple for an identity token with the system sheet and posts it here with the nonce it
// made. The token is Apple's signed proof of who signed in, so this route is gated by that
// proof and the nonce, as /v1/auth/oauth/exchange is gated by its one-time code; it carries
// the same per-address limit. The identity then binds exactly as a browser sign-in does
// (resolveIdentity): by (issuer, subject), and an existing password account links only after
// its password is presented.

const appleIssuer = "https://appleid.apple.com"

// appleNonceRe is the nonce the app made: base64url of random bytes, never sent to Apple as is.
var appleNonceRe = regexp.MustCompile(`^[A-Za-z0-9_-]{16,128}$`)

// appleVerifier checks the signature, issuer and expiry of Apple's identity tokens, with
// Apple's published keys found on first use. The audience is checked by appleIdentity
// against the configured bundle ids.
func (ps *oauthProviders) appleVerifier(ctx context.Context) (*oidc.IDTokenVerifier, error) {
	ps.appleMu.Lock()
	defer ps.appleMu.Unlock()
	if ps.apple == nil {
		prov, err := oidc.NewProvider(oidc.ClientContext(ctx, ps.http), appleIssuer)
		if err != nil {
			return nil, fmt.Errorf("discover apple: %w", err)
		}
		ps.apple = prov.Verifier(&oidc.Config{SkipClientIDCheck: true})
	}
	return ps.apple, nil
}

// appleIdentity turns an identity token into a verified identity. The token must be for one of
// audiences (bundle ids) and carry the SHA-256 (hex) of nonce, which ties it to the sign-in
// this app started.
func (ps *oauthProviders) appleIdentity(ctx context.Context, audiences []string, rawToken, nonce string) (*fedIdentity, error) {
	if !appleNonceRe.MatchString(nonce) {
		return nil, errors.New("apple nonce malformed")
	}
	v, err := ps.appleVerifier(ctx)
	if err != nil {
		return nil, err
	}
	idt, err := v.Verify(ctx, rawToken)
	if err != nil {
		return nil, fmt.Errorf("verify id_token: %w", err)
	}
	if !slices.ContainsFunc(idt.Audience, func(a string) bool { return slices.Contains(audiences, a) }) {
		return nil, errors.New("id_token audience not allowed")
	}
	var c idClaims
	if err := idt.Claims(&c); err != nil {
		return nil, err
	}
	sum := sha256.Sum256([]byte(nonce))
	if c.Nonce == "" || !constantTimeEq(c.Nonce, hex.EncodeToString(sum[:])) {
		return nil, errors.New("id_token nonce mismatch")
	}
	if c.Subject == "" {
		return nil, errors.New("id_token without subject")
	}
	return &fedIdentity{Provider: "apple", Issuer: idt.Issuer, Subject: c.Subject, Email: normEmail(c.Email),
		EmailVerified: truthy(c.EmailVerified)}, nil
}

func (s *svc) registerApple(api huma.API) {
	register(s, api, huma.Operation{OperationID: "auth-apple", Method: http.MethodPost, Path: "/v1/auth/apple",
		Summary: "Sign in with an Apple identity token", Tags: []string{"Auth"}, Security: []map[string][]string{}},
		func(ctx context.Context, in *struct {
			Body struct {
				IDToken string `json:"id_token" maxLength:"8192" doc:"The identity token from Sign in with Apple"`
				Nonce   string `json:"nonce" maxLength:"128" doc:"The random nonce whose SHA-256 (hex) the app gave Apple as the request nonce"`
				Name    string `json:"name,omitempty" maxLength:"200" doc:"The name Apple shares on a person's first sign-in; used only for a new account"`
			}
		}) (*authOut, error) {
			if len(s.d.Cfg.AppleSignInClientIDs) == 0 {
				return nil, httpx.E(404, "apple_off", "Sign in with Apple is not set up on this server.")
			}
			ri := requestInfo(ctx)
			if err := s.limitShared(ctx, "apple:ip:"+ri.IP, loginPerIP, loginWindow); err != nil {
				return nil, err
			}
			id, err := s.oauth.appleIdentity(ctx, s.d.Cfg.AppleSignInClientIDs, in.Body.IDToken, in.Body.Nonce)
			if err != nil {
				s.d.Log.Warn("apple sign-in failed", "err", err)
				return nil, httpx.E(401, "invalid_token", "Apple could not confirm this sign-in. Try again.")
			}
			id.Name = in.Body.Name
			code, errCode := s.resolveIdentity(ctx, id, "", "", ri)
			switch errCode {
			case "":
			case "email_unverified":
				return nil, httpx.E(403, "email_unverified", "Apple did not share a verified email address for this account.")
			case "signup_disabled":
				return nil, httpx.E(403, "signup_disabled", "This server only accepts invited people.")
			default:
				return nil, httpx.Wrap(errors.New("apple sign-in: " + errCode))
			}
			o, err := consumeOneTime(ctx, s.d.DB.Pool, ottOAuthLogin, code)
			if err != nil {
				if db.IsNotFound(err) {
					return nil, errInvalidToken()
				}
				return nil, httpx.Wrap(err)
			}
			return s.finishOAuth(ctx, o, ri)
		})
}
