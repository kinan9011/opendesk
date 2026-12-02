-- The alias (or the address itself, as "") an agent chose to answer a ticket from. NULL follows
-- received_at, the address the customer wrote to (contracts/teams.md "Reply address").
ALTER TABLE tickets ADD COLUMN reply_alias text;
