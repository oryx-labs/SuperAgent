-- What agents did on outside systems (tool calls, git merges/pushes, egress refusals, quota and gateway blocks):
-- the main data source of the security analytics page. Kept per company with row-level security; no parameters or
-- content, only a readable description of the target. Also adds agent_id to audit_event.
CREATE TABLE agent_action (
  company_id  VARCHAR(64)  NOT NULL,
  id          VARCHAR(64)  NOT NULL,
  at          TIMESTAMPTZ(3) NOT NULL,
  user_id     VARCHAR(64),
  agent_id    VARCHAR(64),
  run_kind    VARCHAR(16),
  session_id  VARCHAR(128),
  task_id     VARCHAR(64),
  run_id      VARCHAR(64),
  system      VARCHAR(64)  NOT NULL,
  tool        VARCHAR(128),
  access      VARCHAR(8)   NOT NULL,
  target      VARCHAR(255),
  outcome     VARCHAR(16)  NOT NULL,
  reason      VARCHAR(500),
  credential  VARCHAR(16),
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_agent_action_at ON agent_action (company_id, at DESC);
CREATE INDEX idx_agent_action_agent_at ON agent_action (company_id, agent_id, at DESC);
CREATE INDEX idx_agent_action_system_at ON agent_action (company_id, system, at DESC);

ALTER TABLE agent_action ENABLE ROW LEVEL SECURITY;
ALTER TABLE agent_action FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant ON agent_action
  USING      (company_id = current_setting('app.company_id', true))
  WITH CHECK (company_id = current_setting('app.company_id', true));

ALTER TABLE audit_event ADD COLUMN IF NOT EXISTS agent_id VARCHAR(64);
