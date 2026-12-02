package push

import (
	"context"
	"crypto/rand"
	"crypto/rsa"
	"crypto/x509"
	"encoding/base64"
	"encoding/json"
	"encoding/pem"
	"errors"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"github.com/google/uuid"
	"golang.org/x/oauth2"
)

func fcmToken() string { return "dQw4w9WgXcQ:APA91bH" + strings.Repeat("k", 60) }

func TestNormalizeFCMToken(t *testing.T) {
	good := fcmToken()
	if got, ok := NormalizeFCMToken("  " + good + "\n"); !ok || got != good {
		t.Fatalf("trimmed token: %q %v", got, ok)
	}
	for _, ok := range []string{strings.Repeat("a", 32), strings.Repeat("a", 1024)} {
		if _, good := NormalizeFCMToken(ok); !good {
			t.Errorf("rejected a %d character token", len(ok))
		}
	}
	for _, bad := range []string{"", "short", good + " x", good + "/", strings.Repeat("a", 1025), strings.Repeat("a", 31), "tok\x00en" + strings.Repeat("a", 40)} {
		if _, ok := NormalizeFCMToken(bad); ok {
			t.Errorf("accepted %.20q", bad)
		}
	}
}

func fcmPush() Push {
	nid, tid, wid := uuid.New(), uuid.New(), uuid.New()
	num := int64(1234)
	return Push{Kind: KindAlert, Type: "customer_replied", NotificationID: &nid, TicketID: &tid, TicketNumber: &num, WorkspaceID: &wid, Badge: 3}
}

func decodeMessage(t *testing.T, raw []byte) (msg, android, notification, data map[string]any) {
	t.Helper()
	var top map[string]map[string]any
	if err := json.Unmarshal(raw, &top); err != nil {
		t.Fatal(err)
	}
	msg = top["message"]
	android, _ = msg["android"].(map[string]any)
	notification, _ = android["notification"].(map[string]any)
	data, _ = msg["data"].(map[string]any)
	return
}

// TestFCMMessage: an Android push names identifiers, the type, the ticket number and the badge,
// and nothing a customer wrote. The app builds its text from its own strings (push_<type>_*).
func TestFCMMessage(t *testing.T) {
	p := fcmPush()
	raw, err := FCMMessage(fcmToken(), p, "https://api.example.com")
	if err != nil {
		t.Fatal(err)
	}
	msg, android, n, data := decodeMessage(t, raw)
	if msg["token"] != fcmToken() {
		t.Fatalf("token: %v", msg["token"])
	}
	if android["priority"] != "HIGH" || android["collapse_key"] != p.NotificationID.String() || android["ttl"] != "86400s" {
		t.Fatalf("android: %v", android)
	}
	if n != nil {
		t.Fatalf("an alert is data only, Firebase shows nothing by itself: %v", n)
	}
	if len(android) != 3 {
		t.Fatalf("android carries only priority, ttl and the collapse key: %v", android)
	}
	wantData := map[string]string{"v": "1", "kind": "alert", "server": "https://api.example.com", "type": "customer_replied",
		"workspace_id": p.WorkspaceID.String(), "notification_id": p.NotificationID.String(), "ticket_id": p.TicketID.String(),
		"ticket_number": "1234", "badge": "3"}
	if len(data) != len(wantData) {
		t.Fatalf("data keys: %v", data)
	}
	for k, v := range wantData {
		if data[k] != v {
			t.Errorf("data[%s] = %v, want %q", k, data[k], v)
		}
	}
	for k := range msg {
		if k != "token" && k != "android" && k != "data" {
			t.Errorf("unexpected message key %q", k)
		}
	}
}

// TestFCMAlertIsDataOnly: no notification block ever reaches Google for an alert, and no key of the
// message holds text: only identifiers, the type, the ticket number and the badge.
func TestFCMAlertIsDataOnly(t *testing.T) {
	raw, err := FCMMessage(fcmToken(), fcmPush(), "https://api.example.com")
	if err != nil {
		t.Fatal(err)
	}
	if strings.Contains(string(raw), "notification\"") || strings.Contains(string(raw), "loc_key") || strings.Contains(string(raw), "title") || strings.Contains(string(raw), "body") {
		t.Fatalf("an alert must not carry a notification block or text: %s", raw)
	}
	_, android, n, data := decodeMessage(t, raw)
	if n != nil || android["priority"] != "HIGH" {
		t.Fatalf("data only and high priority: %v %v", n, android)
	}
	for k := range data {
		switch k {
		case "v", "kind", "server", "type", "badge", "ticket_number", "ticket_id", "thread_id", "notification_id", "workspace_id":
		default:
			t.Errorf("unexpected data key %q", k)
		}
	}
}

func TestFCMMessageWithoutTicket(t *testing.T) {
	p := Push{Kind: KindAlert, Type: "ai_balance_out", Badge: 0}
	raw, err := FCMMessage(fcmToken(), p, "https://api.example.com")
	if err != nil {
		t.Fatal(err)
	}
	_, android, n, data := decodeMessage(t, raw)
	if n != nil {
		t.Fatalf("no notification block: %v", n)
	}
	if data["type"] != "ai_balance_out" {
		t.Fatalf("the type names the strings the app shows: %v", data["type"])
	}
	if _, has := android["collapse_key"]; has {
		t.Fatalf("no notification id, no collapse key: %v", android)
	}
	for _, k := range []string{"ticket_id", "ticket_number", "thread_id", "workspace_id", "notification_id"} {
		if _, has := data[k]; has {
			t.Errorf("data has %s without a value", k)
		}
	}
}

func TestFCMMessageBadgeIsDataOnly(t *testing.T) {
	raw, err := FCMMessage(fcmToken(), Push{Kind: KindBadge, Badge: 7}, "https://api.example.com")
	if err != nil {
		t.Fatal(err)
	}
	_, android, n, data := decodeMessage(t, raw)
	if n != nil {
		t.Fatalf("a badge update shows nothing: %v", n)
	}
	if android["priority"] != "NORMAL" || android["collapse_key"] != "badge" {
		t.Fatalf("android: %v", android)
	}
	if data["kind"] != "badge" || data["badge"] != "7" || len(data) != 3 || data["v"] != "1" {
		t.Fatalf("data: %v", data)
	}
}

func TestFCMMessageRefusesUnsafeType(t *testing.T) {
	for _, typ := range []string{"", "Customer", "a b", "x/../y", strings.Repeat("a", 65)} {
		if _, err := FCMMessage(fcmToken(), Push{Kind: KindAlert, Type: typ}, "https://s"); err == nil {
			t.Errorf("type %q accepted", typ)
		}
	}
}

type staticSource string

func (s staticSource) Token() (*oauth2.Token, error) {
	return &oauth2.Token{AccessToken: string(s)}, nil
}

func fcmAgainst(t *testing.T, h http.HandlerFunc) *FCM {
	t.Helper()
	srv := httptest.NewServer(h)
	t.Cleanup(srv.Close)
	return &FCM{ProjectID: "proj-1", Tokens: staticSource("access-123"), HTTP: srv.Client(), URL: srv.URL}
}

func TestFCMSend(t *testing.T) {
	var gotPath, gotAuth, gotType string
	var gotBody []byte
	c := fcmAgainst(t, func(w http.ResponseWriter, r *http.Request) {
		gotPath, gotAuth, gotType = r.URL.Path, r.Header.Get("Authorization"), r.Header.Get("Content-Type")
		gotBody, _ = io.ReadAll(r.Body)
		_, _ = w.Write([]byte(`{"name":"projects/proj-1/messages/1"}`))
	})
	if err := c.Send(context.Background(), fcmToken(), fcmPush(), "https://api.example.com"); err != nil {
		t.Fatal(err)
	}
	if gotPath != "/v1/projects/proj-1/messages:send" || gotAuth != "Bearer access-123" || gotType != "application/json" {
		t.Fatalf("request: %s %s %s", gotPath, gotAuth, gotType)
	}
	if !strings.Contains(string(gotBody), `"type":"customer_replied"`) || strings.Contains(string(gotBody), "notification\"") {
		t.Fatalf("body: %s", gotBody)
	}
}

func TestFCMSendUnregistered(t *testing.T) {
	cases := []struct {
		name   string
		status int
		body   string
	}{
		{"404 unregistered", 404, `{"error":{"code":404,"status":"NOT_FOUND","details":[{"errorCode":"UNREGISTERED"}]}}`},
		{"404 without details", 404, `{"error":{"code":404,"status":"NOT_FOUND"}}`},
		{"403 sender mismatch", 403, `{"error":{"code":403,"status":"PERMISSION_DENIED","details":[{"errorCode":"SENDER_ID_MISMATCH"}]}}`},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			f := fcmAgainst(t, func(w http.ResponseWriter, r *http.Request) { w.WriteHeader(c.status); _, _ = w.Write([]byte(c.body)) })
			if err := f.Send(context.Background(), fcmToken(), fcmPush(), "https://s"); !errors.Is(err, ErrUnregistered) {
				t.Fatalf("err = %v, want ErrUnregistered", err)
			}
		})
	}
}

// TestFCMSendErrorsKeepSecrets: an error names the status and FCM's error code, never the
// device token, the access token or the request body.
func TestFCMSendErrorsKeepSecrets(t *testing.T) {
	tok := fcmToken()
	for _, c := range []struct {
		status int
		body   string
	}{
		{400, `{"error":{"code":400,"status":"INVALID_ARGUMENT","message":"token ` + tok + ` is bad","details":[{"errorCode":"INVALID_ARGUMENT"}]}}`},
		{403, `{"error":{"code":403,"status":"PERMISSION_DENIED","message":"nope"}}`},
		{429, `not json ` + tok},
		{503, ``},
	} {
		f := fcmAgainst(t, func(w http.ResponseWriter, r *http.Request) { w.WriteHeader(c.status); _, _ = w.Write([]byte(c.body)) })
		err := f.Send(context.Background(), tok, fcmPush(), "https://s")
		if err == nil || errors.Is(err, ErrUnregistered) {
			t.Fatalf("status %d: err = %v", c.status, err)
		}
		for _, secret := range []string{tok, "access-123", "customer_replied"} {
			if strings.Contains(err.Error(), secret) {
				t.Errorf("status %d: error holds %q: %v", c.status, secret, err)
			}
		}
		if !strings.Contains(err.Error(), "fcm status") {
			t.Errorf("error should name the provider status: %v", err)
		}
	}
}

func TestFCMSendTransportErrorKeepsURLOut(t *testing.T) {
	c := &FCM{ProjectID: "proj-1", Tokens: staticSource("access-123"), HTTP: &http.Client{}, URL: "http://127.0.0.1:1"}
	err := c.Send(context.Background(), fcmToken(), fcmPush(), "https://s")
	if err == nil || strings.Contains(err.Error(), "proj-1") || strings.Contains(err.Error(), "127.0.0.1:1/") {
		t.Fatalf("err = %v", err)
	}
}

func serviceAccountJSON(project, tokenURI string) string {
	key := "-----BEGIN PRIVATE KEY-----\\nSECRETKEYMATERIAL\\n-----END PRIVATE KEY-----\\n"
	return `{"type":"service_account","project_id":"` + project + `","private_key_id":"k1","private_key":"` + key +
		`","client_email":"fb@` + project + `.iam.gserviceaccount.com","token_uri":"` + tokenURI + `"}`
}

// TestNewFCMErrorsDoNotEchoKey: every refusal is a fixed message; none quotes the input.
func TestNewFCMErrorsDoNotEchoKey(t *testing.T) {
	good := serviceAccountJSON("proj-1", "https://oauth2.googleapis.com/token")
	cases := map[string]string{
		"garbage":            "SECRETKEYMATERIAL not json",
		"not base64 or json": "!!!!SECRETKEYMATERIAL",
		"empty":              "  ",
		"no project":         serviceAccountJSON("", "https://oauth2.googleapis.com/token"),
		"wrong type":         strings.Replace(good, "service_account", "authorized_user", 1),
		"foreign token uri":  serviceAccountJSON("proj-1", "https://evil.example/token"),
		"http token uri":     serviceAccountJSON("proj-1", "http://oauth2.googleapis.com/token"),
		"bad project chars":  serviceAccountJSON("proj/../x", "https://oauth2.googleapis.com/token"),
		"base64 of garbage":  base64.StdEncoding.EncodeToString([]byte("SECRETKEYMATERIAL")),
	}
	for name, in := range cases {
		t.Run(name, func(t *testing.T) {
			_, err := NewFCM(in)
			if err == nil {
				t.Fatal("accepted")
			}
			if strings.Contains(err.Error(), "SECRETKEYMATERIAL") || strings.Contains(err.Error(), "proj/../x") {
				t.Fatalf("error echoes the input: %v", err)
			}
		})
	}
}

func TestNewFCMForms(t *testing.T) {
	key, err := rsa.GenerateKey(rand.Reader, 2048)
	if err != nil {
		t.Fatal(err)
	}
	der, err := x509.MarshalPKCS8PrivateKey(key)
	if err != nil {
		t.Fatal(err)
	}
	pemKey := strings.ReplaceAll(string(pem.EncodeToMemory(&pem.Block{Type: "PRIVATE KEY", Bytes: der})), "\n", `\n`)
	good := `{"type":"service_account","project_id":"proj-1","private_key_id":"k1","private_key":"` + pemKey +
		`","client_email":"fb@proj-1.iam.gserviceaccount.com","token_uri":"https://oauth2.googleapis.com/token"}`
	for name, in := range map[string]string{"raw": good, "padded": "\n " + good + " \n", "base64": base64.StdEncoding.EncodeToString([]byte(good))} {
		c, err := NewFCM(in)
		if err != nil {
			t.Fatalf("%s: %v", name, err)
		}
		if c.ProjectID != "proj-1" || c.URL != fcmHost || c.Tokens == nil || c.HTTP == nil {
			t.Fatalf("%s: %+v", name, c)
		}
	}
}

// A Collab alert names its conversation so a tap opens the thread; it is an identifier like the ticket's.
func TestFCMCollabAlertCarriesTheThread(t *testing.T) {
	tid := uuid.New()
	p := Push{Kind: KindAlert, Type: "collab_mention", ThreadID: &tid}
	raw, err := FCMMessage(fcmToken(), p, "https://api.example.com")
	if err != nil {
		t.Fatal(err)
	}
	_, _, _, data := decodeMessage(t, raw)
	if data["thread_id"] != tid.String() {
		t.Fatalf("thread_id = %q", data["thread_id"])
	}
}
