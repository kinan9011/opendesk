package core

import (
	"strings"
	"testing"

	"github.com/useopendesk/opendesk/internal/config"
)

// TestDeviceToken: each platform accepts only its own token shape.
func TestDeviceToken(t *testing.T) {
	hex := strings.Repeat("ab", 32)
	fcm := "dQw4w9WgXcQ:APA91bH" + strings.Repeat("x", 60)
	cases := []struct {
		name, platform, token string
		want                  bool
	}{
		{"ios hex", "ios", hex, true},
		{"ios uppercase hex is normalized", "ios", strings.ToUpper(hex), true},
		{"ios refuses an fcm token", "ios", fcm, false},
		{"android fcm", "android", fcm, true},
		{"android refuses hex of ios length", "android", "abcd", false},
		{"android refuses spaces", "android", "dQw4 w9WgXcQ" + strings.Repeat("x", 40), false},
		{"android refuses empty", "android", "", false},
		{"unknown platform", "windows", hex, false},
		{"empty platform", "", hex, false},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			if _, ok := deviceToken(c.platform, c.token); ok != c.want {
				t.Fatalf("deviceToken(%q, %.12q...) ok = %v, want %v", c.platform, c.token, ok, c.want)
			}
		})
	}
}

// TestPushModeFor: iOS and Android reach phones independently.
func TestPushModeFor(t *testing.T) {
	cases := []struct {
		name     string
		cfg      config.Config
		platform string
		want     string
	}{
		{"ios direct", config.Config{APNsKey: "k"}, "ios", "direct"},
		{"android off with an apns key", config.Config{APNsKey: "k"}, "android", "off"},
		{"android direct", config.Config{FCMServiceAccount: "{}"}, "android", "direct"},
		{"ios off with an fcm account", config.Config{FCMServiceAccount: "{}"}, "ios", "off"},
		{"relay for both", config.Config{PushRelayURL: "https://r.example"}, "android", "relay"},
		{"relay for ios", config.Config{PushRelayURL: "https://r.example"}, "ios", "relay"},
		{"unknown platform", config.Config{APNsKey: "k", FCMServiceAccount: "{}"}, "windows", "off"},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			if got := pushModeFor(&c.cfg, c.platform); got != c.want {
				t.Fatalf("pushModeFor = %q, want %q", got, c.want)
			}
		})
	}
}
