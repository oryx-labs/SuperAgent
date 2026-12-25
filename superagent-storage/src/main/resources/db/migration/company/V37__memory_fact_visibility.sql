-- Memory facts carry a visibility scope (docs/superagent-agent-security.html §5.7): shared facts (everyone who can
-- reach the agent) or private facts visible only to the member whose credential read the source. A private fact
-- never enters the shared summary or distillation.
ALTER TABLE memory_fact ADD COLUMN IF NOT EXISTS visibility VARCHAR(16) NOT NULL DEFAULT 'SHARED';
ALTER TABLE memory_fact ADD COLUMN IF NOT EXISTS visible_to VARCHAR(64);
