package core

import (
	"strings"
	"testing"

	"github.com/useopendesk/opendesk/internal/config"
	"github.com/useopendesk/opendesk/internal/deps"
	"github.com/useopendesk/opendesk/internal/push"
)

// TestPushRoute: a device is pushed by the sender its platform and mode name, and by none
// when this instance no longer has one.
func TestPushRoute(t *testing.T) {
	full := &svc{d: &deps.Deps{APNs: &push.APNs{}, FCM: &push.FCM{}}, push: &pushSender{relay: &push.RelayClient{}}}
	noRelay := &svc{d: &deps.Deps{APNs: &push.APNs{}, FCM: &push.FCM{}}, push: &pushSender{}}
	apnsOnly := &svc{d: &deps.Deps{APNs: &push.APNs{}}, push: &pushSender{}}
	fcmOnly := &svc{d: &deps.Deps{FCM: &push.FCM{}}, push: &pushSender{}}
	cases := []struct {
		name string
		s    *svc
		dev  pushDevice
		want string
	}{
		{"ios direct", full, pushDevice{mode: "direct", platform: "ios"}, routeAPNs},
		{"android direct", full, pushDevice{mode: "direct", platform: "android"}, routeFCM},
		{"relay ios", full, pushDevice{mode: "relay", platform: "ios"}, routeRelay},
		{"relay android", full, pushDevice{mode: "relay", platform: "android"}, routeRelay},
		{"relay without a client", noRelay, pushDevice{mode: "relay", platform: "android"}, routeNone},
		{"android direct without FCM", apnsOnly, pushDevice{mode: "direct", platform: "android"}, routeNone},
		{"ios direct without APNs", fcmOnly, pushDevice{mode: "direct", platform: "ios"}, routeNone},
		{"unknown platform", full, pushDevice{mode: "direct", platform: "windows"}, routeNone},
		{"unknown mode", full, pushDevice{mode: "other", platform: "ios"}, routeNone},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			if got := c.s.route(c.dev); got != c.want {
				t.Fatalf("route = %q, want %q", got, c.want)
			}
		})
	}
}

// TestRelayServing: a relay needs a sender for at least one platform.
func TestRelayServing(t *testing.T) {
	for name, c := range map[string]struct {
		serve bool
		d     *deps.Deps
		want  bool
	}{
		"off":        {false, &deps.Deps{APNs: &push.APNs{}}, false},
		"apns":       {true, &deps.Deps{APNs: &push.APNs{}}, true},
		"fcm":        {true, &deps.Deps{FCM: &push.FCM{}}, true},
		"no senders": {true, &deps.Deps{}, false},
	} {
		c.d.Cfg = cfgWithRelayServe(c.serve)
		if got := (&svc{d: c.d}).relayServing(); got != c.want {
			t.Errorf("%s: relayServing = %v, want %v", name, got, c.want)
		}
	}
}

func cfgWithRelayServe(on bool) *config.Config { return &config.Config{PushRelayServe: on} }

// TestPushSenderRelay: the relay client exists when any platform pushes through the relay, so an
// instance with an APNs key (iPhones direct) and a relay URL (Android) still reaches Android.
func TestPushSenderRelay(t *testing.T) {
	secret := []byte(strings.Repeat("s", 32))
	for name, c := range map[string]struct {
		cfg  config.Config
		want bool
	}{
		"relay for both":      {config.Config{PushRelayURL: "https://r.example"}, true},
		"ios direct, android": {config.Config{APNsKey: "k", PushRelayURL: "https://r.example"}, true},
		"android direct only": {config.Config{FCMServiceAccount: "{}", APNsKey: "k"}, false},
		"no relay url":        {config.Config{}, false},
	} {
		c.cfg.AuthSecret = secret
		s := &svc{d: &deps.Deps{Cfg: &c.cfg}}
		if got := s.newPushSender().relay != nil; got != c.want {
			t.Errorf("%s: relay client = %v, want %v", name, got, c.want)
		}
	}
}
