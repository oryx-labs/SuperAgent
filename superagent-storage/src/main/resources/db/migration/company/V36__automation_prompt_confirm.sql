-- An admin editing someone else's automation prompt puts it into "waiting for the owner's confirmation": it doesn't
-- run until the owner confirms (docs/superagent-agent-security.html §5.1).
ALTER TABLE automation ADD COLUMN IF NOT EXISTS prompt_pending_confirm BOOLEAN NOT NULL DEFAULT FALSE;
