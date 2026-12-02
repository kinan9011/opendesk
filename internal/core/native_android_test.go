package core

import (
	"context"
	"crypto/ed25519"
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"strconv"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/google/uuid"
	"golang.org/x/oauth2"

	"github.com/useopendesk/opendesk/internal/jobs"
	"github.com/useopendesk/opendesk/internal/push"
)

var androidHeader = []string{"OD-Client", "android/1.0"}

type staticAccess struct{}

func (staticAccess) Token() (*oauth2.Token, error) {
	return &oauth2.Token{AccessToken: "test-access"}, nil
}

// fakeFCM records the messages sent to it; a token in gone answers 404 UNREGISTERED.
type fakeFCM struct {
	mu   sync.Mutex
	msgs []map[string]any
	gone map[string]bool
}

func (f *fakeFCM) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	raw, _ := io.ReadAll(r.Body)
	var body struct {
		Message map[string]any `json:"message"`
	}
	_ = json.Unmarshal(raw, &body)
	f.mu.Lock()
	f.msgs = append(f.msgs, body.Message)
	gone := f.gone[body.Message["token"].(string)]
	f.mu.Unlock()
	if gone {
		w.WriteHeader(http.StatusNotFound)
		_, _ = w.Write([]byte(`{"error":{"code":404,"status":"NOT_FOUND","details":[{"errorCode":"UNREGISTERED"}]}}`))
		return
	}
	_, _ = w.Write([]byte(`{"name":"projects/p/messages/1"}`))
}

func (f *fakeFCM) count() int {
	f.mu.Lock()
	defer f.mu.Unlock()
	return len(f.msgs)
}

func (f *fakeFCM) last() map[string]any {
	f.mu.Lock()
	defer f.mu.Unlock()
	return f.msgs[len(f.msgs)-1]
}

func withFCM(t *testing.T, e *testEnv) *fakeFCM {
	t.Helper()
	fake := &fakeFCM{gone: map[string]bool{}}
	srv := httptest.NewServer(fake)
	t.Cleanup(srv.Close)
	e.d.FCM = &push.FCM{ProjectID: "proj-1", Tokens: staticAccess{}, HTTP: srv.Client(), URL: srv.URL}
	e.d.Cfg.FCMServiceAccount = "configured"
	return fake
}

func fcmRegistrationToken() string {
	return strings.ReplaceAll(uuid.NewString(), "-", "") + ":APA91b" + strings.ReplaceAll(uuid.NewString(), "-", "")
}

func (e *testEnv) androidUser(tag string) (*client, string, string) {
	e.t.Helper()
	c := e.client()
	email := uniqueEmail(e.t, tag)
	r := c.do("POST", "/v1/auth/register", map[string]any{"email": email, "password": goodPassword, "name": "Android " + tag}, androidHeader...)
	if r.Status != 200 || r.str("refresh_token") == "" || r.Header.Get("Set-Cookie") != "" {
		e.t.Fatalf("android register: %d cookie=%q %s", r.Status, r.Header.Get("Set-Cookie"), r.Raw)
	}
	c.token = r.str("access_token")
	return c, email, r.str("refresh_token")
}

// TestAndroidNativeSessions: an Android request without Origin gets its refresh token in the
// body and a session of client android; with an Origin it is a browser like any other.
func TestAndroidNativeSessions(t *testing.T) {
	e := newEnv(t)
	phone, email, _ := e.androidUser("androidsess")
	browser := e.client()
	b := browser.do("POST", "/v1/auth/login", map[string]any{"email": email, "password": goodPassword},
		"OD-Client", "android/1.0", "Origin", "https://evil.example")
	if _, ck := browser.accountCookie(); b.Status != 200 || b.str("refresh_token") != "" || ck == "" {
		t.Fatalf("login with Origin: %d body token=%q cookie=%q", b.Status, b.str("refresh_token"), ck)
	}
	clients := map[string]int{}
	for _, x := range phone.do("GET", "/v1/me/sessions", nil).Body["data"].([]any) {
		m := x.(map[string]any)
		clients[m["client"].(string)]++
		if m["current"] == true && m["client"] != "android" {
			t.Fatalf("current session client = %v", m["client"])
		}
	}
	if clients["android"] != 1 || clients["web"] != 1 {
		t.Fatalf("session clients = %v", clients)
	}
}

// TestAndroidDevices: an Android phone registers its FCM token, is pushed through FCM with
// no ticket text, and is deleted when FCM drops its token or its session ends.
func TestAndroidDevices(t *testing.T) {
	e := newEnv(t)
	fake := withFCM(t, e)
	phone, _, refresh := e.androidUser("androidpush")
	wid := phone.newWorkspace("Android Desk")
	uid := phone.do("GET", "/v1/me", nil).str("user", "id")

	if r := phone.do("POST", "/v1/me/devices", map[string]any{"platform": "android", "token": "not a token", "environment": "production",
		"app_version": "1", "name": "Pixel"}); r.Status != 422 {
		t.Fatalf("malformed android token: %d %s", r.Status, r.Raw)
	}
	if r := phone.do("POST", "/v1/me/devices", map[string]any{"platform": "ios", "token": fcmRegistrationToken(), "environment": "production",
		"app_version": "1", "name": "iPhone"}); r.Status != 422 {
		t.Fatalf("an FCM token registered as ios: %d %s", r.Status, r.Raw)
	}
	tok := fcmRegistrationToken()
	dev := phone.do("POST", "/v1/me/devices", map[string]any{"platform": "android", "token": tok, "environment": "sandbox",
		"app_version": "1.0 (3)", "name": ""})
	if dev.Status != 200 || dev.str("platform") != "android" || dev.str("environment") != "production" || dev.str("name") != "Android" {
		t.Fatalf("android device: %d %s", dev.Status, dev.Raw)
	}
	var sealed []byte
	_ = e.d.DB.Pool.QueryRow(context.Background(), `SELECT token_sealed FROM push_devices WHERE id = $1`, dev.str("id")).Scan(&sealed)
	if opened, err := e.d.Box.Open(sealed); err != nil || string(opened) != tok || strings.Contains(string(sealed), tok) {
		t.Fatalf("token at rest: %v", err)
	}

	nid, tid := e.notify(t, wid, uid, "customer_replied")
	if err := runPush(t, e, jobs.PushNotificationArgs{WorkspaceID: uuid.MustParse(wid), UserID: uuid.MustParse(uid), NotificationID: nid}); err != nil {
		t.Fatal(err)
	}
	if fake.count() != 1 {
		t.Fatalf("fcm pushes = %d", fake.count())
	}
	msg := fake.last()
	raw, _ := json.Marshal(msg)
	if strings.Contains(string(raw), "Refund for order 42") {
		t.Fatalf("ticket text reached FCM: %s", raw)
	}
	data := msg["data"].(map[string]any)
	if msg["token"] != tok || data["ticket_id"] != tid.String() || data["workspace_id"] != wid || data["server"] != e.d.Cfg.APIURL {
		t.Fatalf("message = %s", raw)
	}

	// FCM dropping the token deletes the device.
	fake.gone[tok] = true
	nid2, _ := e.notify(t, wid, uid, "customer_replied")
	_ = runPush(t, e, jobs.PushNotificationArgs{WorkspaceID: uuid.MustParse(wid), UserID: uuid.MustParse(uid), NotificationID: nid2})
	if e.deviceCount("id = $1", dev.str("id")) != 0 {
		t.Fatal("device FCM dropped was kept")
	}

	// A signed-out phone stops at once: logout deletes its devices with the session.
	dev = phone.do("POST", "/v1/me/devices", map[string]any{"platform": "android", "token": fcmRegistrationToken(),
		"environment": "production", "app_version": "1", "name": "Pixel"})
	if dev.Status != 200 {
		t.Fatalf("second device: %d %s", dev.Status, dev.Raw)
	}
	if r := e.client().do("POST", "/v1/auth/logout", map[string]any{"refresh_token": refresh}, androidHeader...); r.Status != 204 {
		t.Fatalf("logout: %d %s", r.Status, r.Raw)
	}
	if e.deviceCount("id = $1", dev.str("id")) != 0 {
		t.Fatal("device kept after logout")
	}
}

// TestAndroidRelay: a relay with an FCM account seals the platform in the token and delivers
// an Android phone's push through FCM without text; an iPhone-only relay refuses Android.
func TestAndroidRelay(t *testing.T) {
	e := newEnv(t)
	fake := withFCM(t, e)
	e.d.Cfg.APIURL = e.srv.URL
	e.d.Cfg.PushRelayServe = true
	key := e.s.instanceKey()
	tok := fcmRegistrationToken()
	reg := e.client().do("POST", "/v1/push/relay/register", map[string]any{"platform": "android", "token": tok, "environment": "production",
		"instance": e.srv.URL + "/"})
	if reg.Status != 200 || strings.Contains(reg.str("relay_token"), tok[:16]) {
		t.Fatalf("relay register: %d %s", reg.Status, reg.Raw)
	}
	rt, err := push.OpenRelayToken(e.d.Box, reg.str("relay_token"))
	if err != nil || rt.Platform != push.PlatformAndroid || rt.Token != tok {
		t.Fatalf("sealed token: %+v %v", rt, err)
	}
	if r := e.client().do("POST", "/v1/push/relay/register", map[string]any{"platform": "android", "token": hexToken(t)[:10], "environment": "production",
		"instance": e.srv.URL}); r.Status != 422 {
		t.Fatalf("short android token: %d", r.Status)
	}

	nid, tid, wid := uuid.New(), uuid.New(), uuid.New()
	num := int64(5)
	p := push.Push{Kind: push.KindAlert, Type: "assigned", NotificationID: &nid, TicketID: &tid, TicketNumber: &num, WorkspaceID: &wid, Badge: 1}
	body, _ := json.Marshal(push.RelaySend{RelayToken: reg.str("relay_token"), Push: p})
	now := strconv.FormatInt(time.Now().Unix(), 10)
	send := func(k ed25519.PrivateKey) resp {
		return e.client().doRaw("POST", "/v1/push/relay/send", body, push.HeaderInstance, e.srv.URL, push.HeaderTimestamp, now, push.HeaderSignature, push.Sign(k, now, body))
	}
	if r := send(key); r.Status != 204 || fake.count() != 1 {
		t.Fatalf("relay send: %d %s fcm=%d", r.Status, r.Raw, fake.count())
	}
	other, _ := push.InstanceKey([]byte("another-auth-secret-another-secret-00"))
	if r := send(other); r.Status != 401 || fake.count() != 1 {
		t.Fatalf("a foreign signature reached FCM: %d", r.Status)
	}
	fake.gone[tok] = true
	if r := send(key); r.Status != 410 {
		t.Fatalf("FCM dropped the token: %d %s", r.Status, r.Raw)
	}

	// A relay without an FCM account does not seal Android tokens.
	e.d.FCM = nil
	if r := e.client().do("POST", "/v1/push/relay/register", map[string]any{"platform": "android", "token": tok, "environment": "production",
		"instance": e.srv.URL}); r.Status != 422 {
		t.Fatalf("relay without FCM sealed an Android token: %d", r.Status)
	}
}
