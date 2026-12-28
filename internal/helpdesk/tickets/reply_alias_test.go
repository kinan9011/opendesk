package tickets_test

import (
	"testing"

	"github.com/useopendesk/opendesk/internal/domain"
	"github.com/useopendesk/opendesk/internal/helpdesk/hdtest"
)

// A reply may answer as one of its address's aliases (from_alias); the ticket keeps the choice
// until its reply address changes (contracts/teams.md "Reply address").
func TestReplyFromAlias(t *testing.T) {
	e, ws := newEnv(t)
	mb, other := addMailbox(t, e, ws), addMailbox(t, e, ws)
	e.Exec(`UPDATE mailboxes SET aliases = ARRAY['sales@acme.test'] WHERE id = $1`, mb)
	var tk domain.Ticket
	e.Do("POST", "/v1/tickets", ws.Admin.As(ws), map[string]any{"subject": "Order", "body_html": "<p>x</p>", "kind": "note",
		"mailbox_id": mb.String(), "contact": map[string]any{"email": "c@example.com"}}).Want(t, 201).JSON(t, &tk)
	msgs := "/v1/tickets/" + tk.ID.String() + "/messages"
	reply := func(extra map[string]any) *hdtest.Resp {
		body := map[string]any{"kind": "reply", "body_html": "<p>hi</p>"}
		for k, v := range extra {
			body[k] = v
		}
		return e.Do("POST", msgs, ws.Agent.As(ws), body)
	}

	if got := getTicket(t, e, ws, tk.ID); got.ReplyAlias != nil {
		t.Fatalf("a new ticket follows received_at: %v", *got.ReplyAlias)
	}
	reply(map[string]any{"from_alias": "Sales@Acme.test"}).Want(t, 201)
	if got := getTicket(t, e, ws, tk.ID); got.ReplyAlias == nil || *got.ReplyAlias != "sales@acme.test" {
		t.Fatalf("reply_alias %v", got.ReplyAlias)
	}
	// The address itself is stored as "".
	var mbEmail string
	e.Scalar(`SELECT email FROM mailboxes WHERE id = $1`, &mbEmail, mb)
	reply(map[string]any{"from_alias": mbEmail}).Want(t, 201)
	if got := getTicket(t, e, ws, tk.ID); got.ReplyAlias == nil || *got.ReplyAlias != "" {
		t.Fatalf("the address itself: %v", got.ReplyAlias)
	}

	// Anything else, a note, or a Collab address as well is refused.
	reply(map[string]any{"from_alias": "nobody@acme.test"}).Want(t, 422)
	reply(map[string]any{"kind": "note", "from_alias": "sales@acme.test"}).Want(t, 422)
	reply(map[string]any{"from_alias": "sales@acme.test", "from_account": map[string]any{"account_id": tk.ID.String()}}).Want(t, 422)

	// A key that may only write notes has no say in the reply address.
	notes := hdtest.Auth{Bearer: e.APIKey(ws, "tickets:notes")}
	e.Do("POST", msgs, notes, map[string]any{"kind": "note", "body_html": "Hi", "from_alias": "sales@acme.test"}).Want(t, 403)

	// Another reply address drops the choice.
	reply(map[string]any{"from_alias": "sales@acme.test"}).Want(t, 201)
	e.Do("PATCH", "/v1/tickets/"+tk.ID.String(), ws.Agent.As(ws), map[string]any{"mailbox_id": other.String()}).Want(t, 200)
	if got := getTicket(t, e, ws, tk.ID); got.ReplyAlias != nil {
		t.Fatalf("a new reply address clears the alias: %v", *got.ReplyAlias)
	}
}
