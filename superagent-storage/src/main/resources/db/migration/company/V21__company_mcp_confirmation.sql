-- Company built-in MCP: write / destructive tool calls wait for their initiator's confirmation
-- (docs/superagent-company-mcp.html §5.10). Company-scoped like the rest of the company MCP tables.
-- One record is one turn's (or task's) authorisation for exactly these arguments; a confirmed one lets the same
-- call through again within its expiry.

CREATE TABLE company_mcp_confirmation (
  company_id    VARCHAR(64)   NOT NULL,
  id            VARCHAR(64)   NOT NULL,
  system_id     VARCHAR(128)  NOT NULL,
  operation_id  VARCHAR(128)  NOT NULL,
  tool          VARCHAR(64)   NOT NULL,
  risk          VARCHAR(16)   NOT NULL,
  scope_key     VARCHAR(400)  NOT NULL,
  args_hash     VARCHAR(64)   NOT NULL,
  params_digest VARCHAR(500),
  requester     VARCHAR(128)  NOT NULL,
  agent_id      VARCHAR(128),
  session_id    VARCHAR(128),
  message_id    VARCHAR(128),
  task_id       VARCHAR(128),
  run_kind      VARCHAR(16),
  status        VARCHAR(16)   NOT NULL,
  decided_by    VARCHAR(128),
  decided_at    TIMESTAMPTZ(3),
  created_at    TIMESTAMPTZ(3) NOT NULL,
  expires_at    TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_company_mcp_confirmation_scope ON company_mcp_confirmation (company_id, scope_key, operation_id, args_hash);
CREATE INDEX idx_company_mcp_confirmation_pending ON company_mcp_confirmation (company_id, requester, status, expires_at);

ALTER TABLE company_mcp_call ADD COLUMN confirmed_by VARCHAR(128);

ALTER TABLE company_mcp_confirmation ENABLE ROW LEVEL SECURITY;
ALTER TABLE company_mcp_confirmation FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant ON company_mcp_confirmation
  USING      (company_id = current_setting('app.company_id', true))
  WITH CHECK (company_id = current_setting('app.company_id', true));
