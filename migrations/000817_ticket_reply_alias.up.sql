-- The alias (or the address itself, as "") an agent chose to answer a ticket from. NULL follows
-- received_at, the address the customer wrote to (contracts/teams.md "Reply address").
-- Written to run twice: the 0.4.23 prereleases applied it as 000787 and v0.4.27 as 000812, so a database
-- that comes from one of them already has the column.
ALTER TABLE tickets ADD COLUMN IF NOT EXISTS reply_alias text;
