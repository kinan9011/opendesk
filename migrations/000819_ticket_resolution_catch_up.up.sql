-- Catch-up for databases that came from the fork's v0.4.27: they applied the fork's own 000811 to
-- 000813 and so skipped upstream's 000811_ticket_resolution and 000813_session_rotation_access.
-- These are those two migrations, written to run on a database that has them and on one that lacks them.

-- solved_at describes the current spell in solved/closed. Reports count the
-- ticket once, even while it is open again.
ALTER TABLE tickets ADD COLUMN IF NOT EXISTS first_solved_at timestamptz;

-- A ticket created finished may have no status change or solve timestamp.
UPDATE tickets SET solved_at = COALESCE(closed_at, created_at)
WHERE status IN ('solved', 'closed') AND solved_at IS NULL;

-- Only an actual transition into a finished status is a solve. A held reply
-- can leave a timeline entry with the same status on both sides. A first solve
-- already recorded stays: the trigger below may know one the timeline does not.
WITH history AS (
    SELECT workspace_id, ticket_id, min(created_at) AS first_at
    FROM activities
    WHERE type = 'status_changed' AND data->>'to' IN ('solved', 'closed')
      AND data->>'from' IN ('open', 'pending', 'on_hold')
    GROUP BY workspace_id, ticket_id
)
UPDATE tickets t SET first_solved_at = LEAST(t.solved_at, h.first_at)
FROM history h WHERE t.workspace_id = h.workspace_id AND t.id = h.ticket_id
  AND t.first_solved_at IS NULL;

UPDATE tickets SET first_solved_at = solved_at
WHERE solved_at IS NOT NULL AND first_solved_at IS NULL;

CREATE INDEX IF NOT EXISTS tickets_ws_first_solved_idx ON tickets (workspace_id, first_solved_at)
WHERE first_solved_at IS NOT NULL;

-- Every writer, including imports and delivery failures, keeps the first
-- solve. On reopen, hand the start of the stopped clock to SyncSLAPause
-- before clearing solved_at. It applies the team's hours in this transaction.
CREATE OR REPLACE FUNCTION ticket_resolution() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    NEW.first_solved_at := COALESCE(NEW.first_solved_at, NEW.solved_at);
    IF TG_OP = 'UPDATE' AND OLD.solved_at IS NOT NULL AND NEW.solved_at IS NULL
       AND OLD.sla_policy_id IS NOT NULL THEN
        NEW.sla_paused_at := OLD.solved_at;
    END IF;
    RETURN NEW;
END $$;

DROP TRIGGER IF EXISTS tickets_resolution ON tickets;
CREATE TRIGGER tickets_resolution BEFORE INSERT OR UPDATE OF solved_at ON tickets
FOR EACH ROW EXECUTE FUNCTION ticket_resolution();

-- The access token a refresh issued, until a request uses it: a replay of the previous
-- refresh token while it is still unused means the answer never reached the client.
ALTER TABLE sessions ADD COLUMN IF NOT EXISTS rotation_access_id uuid;
