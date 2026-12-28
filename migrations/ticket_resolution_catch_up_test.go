package migrations_test

import (
	"context"
	"testing"

	"github.com/jackc/pgx/v5"

	"github.com/useopendesk/opendesk/internal/testdb"
	"github.com/useopendesk/opendesk/migrations"
)

// Databases from the fork's v0.4.27 stand at 813 without upstream's 811 and 813, which 819 brings.
// It runs here on bare tables in a schema of its own, rolled back at the end, and twice: every
// other database already has what it adds.
func TestTicketResolutionCatchUp(t *testing.T) {
	url := testdb.URL()
	if url == "" {
		t.Skip(testdb.SkipMessage)
	}
	ctx := context.Background()
	conn, err := pgx.Connect(ctx, url)
	if err != nil {
		t.Fatal(err)
	}
	defer conn.Close(ctx)
	tx, err := conn.Begin(ctx)
	if err != nil {
		t.Fatal(err)
	}
	defer func() { _ = tx.Rollback(ctx) }()
	exec := func(sql string) {
		t.Helper()
		if _, err := tx.Exec(ctx, sql); err != nil {
			t.Fatal(err)
		}
	}
	check := func(want map[string]string) {
		t.Helper()
		for id, day := range want {
			var got string
			if err := tx.QueryRow(ctx, `SELECT COALESCE(to_char(first_solved_at, 'DD'), '') FROM tickets WHERE id = $1`, id).Scan(&got); err != nil || got != day {
				t.Errorf("%s: first solved on %q, want %q (%v)", id, got, day, err)
			}
		}
	}
	body, err := migrations.FS.ReadFile("000819_ticket_resolution_catch_up.up.sql")
	if err != nil {
		t.Fatal(err)
	}

	exec(`CREATE SCHEMA catch_up_test; SET LOCAL search_path TO catch_up_test;
		CREATE TABLE sessions (id int);
		CREATE TABLE activities (workspace_id int DEFAULT 1, ticket_id text, type text DEFAULT 'status_changed', data jsonb, created_at timestamptz);
		CREATE TABLE tickets (workspace_id int DEFAULT 1, id text, status text, created_at timestamptz DEFAULT '2026-01-01',
			closed_at timestamptz, solved_at timestamptz, sla_policy_id int, sla_paused_at timestamptz);
		INSERT INTO tickets (id, status, solved_at) VALUES ('solved', 'solved', '2026-01-05'), ('reopened', 'open', NULL),
			('solved twice', 'solved', '2026-01-07'), ('created solved', 'solved', NULL), ('never', 'open', NULL);
		INSERT INTO activities (ticket_id, data, created_at) VALUES
			('solved', '{"from": "open", "to": "solved"}', '2026-01-05'),
			('reopened', '{"from": "open", "to": "solved"}', '2026-01-03'),
			('solved twice', '{"from": "pending", "to": "solved"}', '2026-01-02'),
			('solved twice', '{"from": "open", "to": "solved"}', '2026-01-07'),
			('never', '{"from": "solved", "to": "solved"}', '2026-01-02');`)
	exec(string(body))
	want := map[string]string{"solved": "05", "reopened": "03", "solved twice": "02", "created solved": "01", "never": ""}
	check(want)
	exec(`UPDATE sessions SET rotation_access_id = NULL`)

	// Created solved, reopened, solved again: only the trigger knows the first solve.
	exec(`INSERT INTO tickets (id, status, solved_at) VALUES ('imported', 'solved', '2026-01-01');
		UPDATE tickets SET status = 'open', solved_at = NULL WHERE id = 'imported';
		UPDATE tickets SET status = 'solved', solved_at = '2026-01-06' WHERE id = 'imported';
		INSERT INTO activities (ticket_id, data, created_at) VALUES ('imported', '{"from": "open", "to": "solved"}', '2026-01-06');`)
	exec(string(body))
	want["imported"] = "01"
	check(want)
}
