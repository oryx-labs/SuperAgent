-- Company built-in MCP (docs/superagent-company-mcp.html): systems, their operations (tools) and the call log.
-- Company-scoped: every row carries company_id and row-level security keeps companies apart.

CREATE TABLE company_mcp_system (
  company_id        VARCHAR(64)   NOT NULL,
  id                VARCHAR(64)   NOT NULL,
  name              VARCHAR(200)  NOT NULL,
  description       VARCHAR(1000),
  category          VARCHAR(64),
  base_url          VARCHAR(1024) NOT NULL,
  auth_method       VARCHAR(32)   NOT NULL DEFAULT 'NONE',
  credential_cipher TEXT,
  config_json       TEXT,
  enabled           BOOLEAN       NOT NULL DEFAULT FALSE,
  created_by        VARCHAR(128),
  updated_by        VARCHAR(128),
  created_at        TIMESTAMPTZ(3) NOT NULL,
  updated_at        TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id)
);

CREATE TABLE company_mcp_operation (
  company_id     VARCHAR(64)   NOT NULL,
  id             VARCHAR(64)   NOT NULL,
  system_id      VARCHAR(64)   NOT NULL,
  key            VARCHAR(64)   NOT NULL,
  name           VARCHAR(200)  NOT NULL,
  description    VARCHAR(2000),
  method         VARCHAR(16)   NOT NULL,
  path           VARCHAR(1024) NOT NULL,
  params_schema  TEXT,
  response_config TEXT,
  risk           VARCHAR(16)   NOT NULL DEFAULT 'read',
  enabled        BOOLEAN       NOT NULL DEFAULT FALSE,
  created_by     VARCHAR(128),
  updated_by     VARCHAR(128),
  created_at     TIMESTAMPTZ(3) NOT NULL,
  updated_at     TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id),
  UNIQUE (company_id, key)
);
CREATE INDEX idx_company_mcp_operation_system ON company_mcp_operation (company_id, system_id);

CREATE TABLE company_mcp_call (
  company_id    VARCHAR(64)   NOT NULL,
  id            VARCHAR(64)   NOT NULL,
  system_id     VARCHAR(64),
  operation_id  VARCHAR(64),
  tool          VARCHAR(64)   NOT NULL,
  user_id       VARCHAR(128),
  agent_id      VARCHAR(128),
  run_kind      VARCHAR(16),
  allowed       BOOLEAN       NOT NULL,
  reason        VARCHAR(500),
  status        VARCHAR(16)   NOT NULL,
  http_status   INTEGER,
  duration_ms   INTEGER       NOT NULL DEFAULT 0,
  params_digest VARCHAR(500),
  created_at    TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_company_mcp_call_time ON company_mcp_call (company_id, created_at DESC);
CREATE INDEX idx_company_mcp_call_tool ON company_mcp_call (company_id, tool);

ALTER TABLE company_mcp_system ENABLE ROW LEVEL SECURITY;
ALTER TABLE company_mcp_system FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant ON company_mcp_system
  USING      (company_id = current_setting('app.company_id', true))
  WITH CHECK (company_id = current_setting('app.company_id', true));

ALTER TABLE company_mcp_operation ENABLE ROW LEVEL SECURITY;
ALTER TABLE company_mcp_operation FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant ON company_mcp_operation
  USING      (company_id = current_setting('app.company_id', true))
  WITH CHECK (company_id = current_setting('app.company_id', true));

ALTER TABLE company_mcp_call ENABLE ROW LEVEL SECURITY;
ALTER TABLE company_mcp_call FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant ON company_mcp_call
  USING      (company_id = current_setting('app.company_id', true))
  WITH CHECK (company_id = current_setting('app.company_id', true));
