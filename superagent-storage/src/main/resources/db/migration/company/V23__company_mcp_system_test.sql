-- Company built-in MCP: the latest connectivity test of each system ("测试连接", docs/superagent-company-mcp.html §14).

CREATE TABLE company_mcp_system_test (
  company_id   VARCHAR(64)   NOT NULL,
  system_id    VARCHAR(64)   NOT NULL,
  ok           BOOLEAN       NOT NULL,
  http_status  INTEGER,
  message      VARCHAR(500),
  duration_ms  INTEGER       NOT NULL DEFAULT 0,
  tested_by    VARCHAR(128),
  tested_at    TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, system_id)
);

ALTER TABLE company_mcp_system_test ENABLE ROW LEVEL SECURITY;
ALTER TABLE company_mcp_system_test FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant ON company_mcp_system_test
  USING      (company_id = current_setting('app.company_id', true))
  WITH CHECK (company_id = current_setting('app.company_id', true));
