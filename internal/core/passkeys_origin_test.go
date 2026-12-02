package core

import (
	"crypto/ecdsa"
	"crypto/rand"
	"crypto/sha256"
	"encoding/json"
	"fmt"
	"strings"
	"testing"

	"github.com/fxamacker/cbor/v2"
	"github.com/go-webauthn/webauthn/protocol"
	"github.com/go-webauthn/webauthn/webauthn"
	"github.com/google/uuid"

	"github.com/useopendesk/opendesk/internal/config"
)

// fingerprint is 32 distinct bytes as the config spells them: upper case hex pairs with colons.
func fingerprint(seed byte) (string, string) {
	raw := make([]byte, 32)
	pairs := make([]string, 32)
	for i := range raw {
		raw[i] = seed + byte(i)
		pairs[i] = fmt.Sprintf("%02X", raw[i])
	}
	return strings.Join(pairs, ":"), "android:apk-key-hash:" + b64.EncodeToString(raw)
}

func TestAndroidPasskeyOriginsFromFingerprints(t *testing.T) {
	a, wantA := fingerprint(1)
	b, wantB := fingerprint(100)
	got := androidPasskeyOrigins([]string{a, b, "not hex", "AA:BB"})
	if len(got) != 2 || got[0] != wantA || got[1] != wantB {
		t.Fatalf("origins = %v", got)
	}
	if androidPasskeyOrigins(nil) != nil {
		t.Fatal("no fingerprints, no origins")
	}
}

// assertionFor signs a discoverable sign-in for the relying party with the given client data origin.
func (k *softKey) assertionFor(challenge, origin string, count uint32) []byte {
	k.t.Helper()
	k.count = count
	ad := k.authData(0x01|0x04, nil)
	cd, _ := json.Marshal(map[string]any{"type": "webauthn.get", "challenge": challenge, "origin": origin, "androidPackageName": "de.swovo.opendesk"})
	cdh := sha256.Sum256(cd)
	digest := sha256.Sum256(append(append([]byte{}, ad...), cdh[:]...))
	sig, err := ecdsa.SignASN1(rand.Reader, k.priv, digest[:])
	if err != nil {
		k.t.Fatal(err)
	}
	body, _ := json.Marshal(map[string]any{
		"id": b64.EncodeToString(k.credID), "rawId": b64.EncodeToString(k.credID), "type": "public-key",
		"response": map[string]any{
			"clientDataJSON": b64.EncodeToString(cd), "authenticatorData": b64.EncodeToString(ad),
			"signature": b64.EncodeToString(sig), "userHandle": b64.EncodeToString(k.handle),
		},
		"clientExtensionResults": map[string]any{},
	})
	return body
}

// The relying party's real verification: an assertion from the Android app verifies, one from an
// unknown certificate does not, and the web origin keeps working.
func TestAndroidPasskeyAssertionsVerifyOnlyForTheConfiguredCertificates(t *testing.T) {
	known, knownOrigin := fingerprint(1)
	_, strangerOrigin := fingerprint(200)
	cfg := &config.Config{AppURL: "http://" + testRPID, AndroidAppPackage: "de.swovo.opendesk", AndroidAppFingerprints: []string{known}}
	withAndroid := newWebAuthn(cfg)
	withoutAndroid := newWebAuthn(&config.Config{AppURL: "http://" + testRPID})
	if withAndroid == nil || withoutAndroid == nil {
		t.Fatal("no relying party")
	}

	key := newSoftKey(t)
	uid := uuid.New()
	key.handle = uid[:]
	enc, _ := cbor.CoreDetEncOptions().EncMode()
	cose, err := enc.Marshal(map[int]any{1: 2, 3: -7, -1: 1, -2: key.priv.X.FillBytes(make([]byte, 32)), -3: key.priv.Y.FillBytes(make([]byte, 32))})
	if err != nil {
		t.Fatal(err)
	}
	user := &passkeyUser{id: uid, email: "a@acme.test", creds: []webauthn.Credential{{ID: key.credID, PublicKey: cose}}}
	handler := func(rawID, userHandle []byte) (webauthn.User, error) { return user, nil }

	try := func(rp *webauthn.WebAuthn, origin string, count uint32) error {
		t.Helper()
		_, session, err := rp.BeginDiscoverableLogin()
		if err != nil {
			t.Fatal(err)
		}
		parsed, err := protocol.ParseCredentialRequestResponseBytes(key.assertionFor(session.Challenge, origin, count))
		if err != nil {
			t.Fatalf("parse: %v", err)
		}
		_, _, err = rp.ValidatePasskeyLogin(handler, *session, parsed)
		return err
	}

	if err := try(withAndroid, knownOrigin, 1); err != nil {
		t.Fatalf("the app's own origin was refused: %v", err)
	}
	if err := try(withAndroid, strangerOrigin, 2); err == nil {
		t.Fatal("an unknown certificate's origin was accepted")
	}
	if err := try(withAndroid, testOrigin, 3); err != nil {
		t.Fatalf("the web origin stopped working: %v", err)
	}
	if err := try(withAndroid, "https://evil.example", 4); err == nil {
		t.Fatal("another web origin was accepted")
	}
	// Nothing configured: the app's origin is refused, the web origin is the only one.
	if err := try(withoutAndroid, knownOrigin, 5); err == nil {
		t.Fatal("an android origin was accepted without ANDROID_APP_FINGERPRINTS")
	}
	if err := try(withoutAndroid, testOrigin, 6); err != nil {
		t.Fatalf("web origin without android config: %v", err)
	}
}
