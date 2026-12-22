-- Company built-in MCP: each employee's own credential for systems that act as the person (personal token;
-- docs/superagent-company-mcp.html §5.5, §16.4). Company-scoped with row-level security like the rest.

CREATE TABLE company_mcp_credential (
  company_id    VARCHAR(64)   NOT NULL,
  system_id     VARCHAR(64)   NOT NULL,
  owner         VARCHAR(128)  NOT NULL,
  secret_cipher TEXT          NOT NULL,
  account_label VARCHAR(200),
  updated_at    TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, system_id, owner)
);

ALTER TABLE company_mcp_credential ENABLE ROW LEVEL SECURITY;
ALTER TABLE company_mcp_credential FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant ON company_mcp_credential
  USING      (company_id = current_setting('app.company_id', true))
  WITH CHECK (company_id = current_setting('app.company_id', true));
