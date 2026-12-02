package push

import (
	"bytes"
	"context"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"regexp"
	"strconv"
	"strings"
	"time"

	"golang.org/x/oauth2"
	"golang.org/x/oauth2/google"
)

// FCM sends pushes to the Android app through Firebase Cloud Messaging (HTTP v1). An
// Android push carries identifiers, the notification type, the ticket number and the badge,
// never text a customer wrote, and no notification block: the app builds the notification
// itself from its own strings (push_<type>_title and push_<type>_body), so it can add actions.

const (
	fcmHost  = "https://fcm.googleapis.com"
	fcmScope = "https://www.googleapis.com/auth/firebase.messaging"
	// fcmTokenURI is the only token endpoint a service account may name.
	fcmTokenURI = "https://oauth2.googleapis.com/token"
	fcmTTL      = "86400s"
)

var (
	fcmTokenRe   = regexp.MustCompile(`^[A-Za-z0-9_:-]+$`)
	fcmProjectRe = regexp.MustCompile(`^[a-z][a-z0-9-]{4,29}$`)
	pushTypeRe   = regexp.MustCompile(`^[a-z][a-z0-9_]{0,63}$`)
)

// NormalizeFCMToken trims an FCM registration token and reports whether it is well formed.
func NormalizeFCMToken(s string) (string, bool) {
	s = strings.TrimSpace(s)
	return s, len(s) >= 32 && len(s) <= 1024 && fcmTokenRe.MatchString(s)
}

// FCM is a Firebase Cloud Messaging HTTP v1 sender.
type FCM struct {
	ProjectID string
	// Tokens yields the OAuth access token for the service account, cached until it expires.
	Tokens oauth2.TokenSource
	HTTP   *http.Client
	// URL is the FCM origin; tests replace it.
	URL string
}

// NewFCM reads a Firebase service account key (JSON, or base64 of the JSON). Errors are
// fixed messages: they never echo the key.
func NewFCM(serviceAccount string) (*FCM, error) {
	raw := strings.TrimSpace(serviceAccount)
	if raw == "" {
		return nil, errors.New("push: FCM_SERVICE_ACCOUNT is empty")
	}
	if !strings.HasPrefix(raw, "{") {
		decoded, err := base64.StdEncoding.DecodeString(strings.Join(strings.Fields(raw), ""))
		if err != nil {
			return nil, errors.New("push: FCM_SERVICE_ACCOUNT is neither JSON nor base64-encoded JSON")
		}
		raw = string(decoded)
	}
	var meta struct {
		Type      string `json:"type"`
		ProjectID string `json:"project_id"`
		TokenURI  string `json:"token_uri"`
	}
	if err := json.Unmarshal([]byte(raw), &meta); err != nil {
		return nil, errors.New("push: FCM_SERVICE_ACCOUNT is not a service account key")
	}
	if meta.Type != "service_account" || !fcmProjectRe.MatchString(meta.ProjectID) {
		return nil, errors.New("push: FCM_SERVICE_ACCOUNT must be a Firebase service account key with a project_id")
	}
	// The key signs a token request to this address: only Google's.
	if meta.TokenURI != fcmTokenURI {
		return nil, errors.New("push: FCM_SERVICE_ACCOUNT names an unexpected token_uri")
	}
	cfg, err := google.JWTConfigFromJSON([]byte(raw), fcmScope)
	if err != nil {
		return nil, errors.New("push: FCM_SERVICE_ACCOUNT is not a usable service account key")
	}
	hc := &http.Client{Timeout: 15 * time.Second}
	ctx := context.WithValue(context.Background(), oauth2.HTTPClient, hc)
	return &FCM{ProjectID: meta.ProjectID, Tokens: oauth2.ReuseTokenSource(nil, cfg.TokenSource(ctx)), HTTP: hc, URL: fcmHost}, nil
}

// FCMMessage builds the HTTP v1 request body for one device. server is the instance's API URL.
func FCMMessage(token string, p Push, server string) ([]byte, error) {
	badge := strconv.Itoa(p.Badge)
	if p.Kind == KindBadge {
		return json.Marshal(map[string]any{"message": map[string]any{
			"token":   token,
			"android": map[string]any{"priority": "NORMAL", "collapse_key": "badge", "ttl": fcmTTL},
			"data":    map[string]string{"v": "1", "kind": "badge", "badge": badge},
		}})
	}
	if !pushTypeRe.MatchString(p.Type) {
		return nil, errors.New("push: notification type is malformed")
	}
	// An alert is data only: Firebase shows nothing by itself, so the app always builds the notification
	// (with its reply, assign and mark-read actions) from its own strings, in every app state.
	android := map[string]any{"priority": "HIGH", "ttl": fcmTTL}
	data := map[string]string{"v": "1", "kind": "alert", "server": server, "type": p.Type, "badge": badge}
	if p.TicketNumber != nil {
		data["ticket_number"] = strconv.FormatInt(*p.TicketNumber, 10)
	}
	if p.TicketID != nil {
		data["ticket_id"] = p.TicketID.String()
	}
	if p.ThreadID != nil {
		data["thread_id"] = p.ThreadID.String()
	}
	if p.NotificationID != nil {
		android["collapse_key"] = p.NotificationID.String()
		data["notification_id"] = p.NotificationID.String()
	}
	if p.WorkspaceID != nil {
		data["workspace_id"] = p.WorkspaceID.String()
	}
	return json.Marshal(map[string]any{"message": map[string]any{"token": token, "android": android, "data": data}})
}

// Send delivers one push to a registration token. ErrUnregistered means FCM no longer
// accepts the token (app removed, token rotated, token for another sender).
func (c *FCM) Send(ctx context.Context, token string, p Push, server string) error {
	body, err := FCMMessage(token, p, server)
	if err != nil {
		return err
	}
	access, err := c.Tokens.Token()
	if err != nil {
		return errors.New("push: fcm access token unavailable")
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, c.URL+"/v1/projects/"+c.ProjectID+"/messages:send", bytes.NewReader(body))
	if err != nil {
		return err
	}
	req.Header.Set("Authorization", "Bearer "+access.AccessToken)
	req.Header.Set("Content-Type", "application/json")
	resp, err := c.HTTP.Do(req)
	if err != nil {
		// The request URL names the project; the error keeps only the cause.
		var ue *url.Error
		if errors.As(err, &ue) {
			err = ue.Err
		}
		return fmt.Errorf("push: fcm request: %w", err)
	}
	raw, _ := io.ReadAll(io.LimitReader(resp.Body, 8192))
	resp.Body.Close()
	if resp.StatusCode == http.StatusOK {
		return nil
	}
	var apiErr struct {
		Error struct {
			Status  string `json:"status"`
			Details []struct {
				ErrorCode string `json:"errorCode"`
			} `json:"details"`
		} `json:"error"`
	}
	_ = json.Unmarshal(raw, &apiErr)
	code := ""
	for _, d := range apiErr.Error.Details {
		if d.ErrorCode != "" {
			code = d.ErrorCode
		}
	}
	switch {
	case resp.StatusCode == http.StatusNotFound, code == "UNREGISTERED",
		resp.StatusCode == http.StatusForbidden && code == "SENDER_ID_MISMATCH":
		return ErrUnregistered
	}
	// Only FCM's own status words reach the error: its message text may quote the request.
	return fmt.Errorf("push: fcm status %d %s", resp.StatusCode, safeWord(code, apiErr.Error.Status))
}

var errorWordRe = regexp.MustCompile(`^[A-Z][A-Z_]{1,40}$`)

// safeWord returns the first of words that is an upper-case status word.
func safeWord(words ...string) string {
	for _, w := range words {
		if errorWordRe.MatchString(w) {
			return w
		}
	}
	return ""
}
