-- External operations with side effects (PR, merge, push, message, document write), recorded before they run so the
-- version that was approved is the version that executes (docs/superagent-agent-security.html §5.4).
CREATE TABLE protected_operation (
  company_id       VARCHAR(64)  NOT NULL,
  id               VARCHAR(64)  NOT NULL,
  operation_key    VARCHAR(255) NOT NULL,
  task_id          VARCHAR(64),
  step             VARCHAR(128),
  user_id          VARCHAR(64),
  credential       VARCHAR(32),
  tool             VARCHAR(128) NOT NULL,
  target           VARCHAR(255),
  params_json      TEXT,
  content_version  VARCHAR(128),
  status           VARCHAR(24)  NOT NULL,
  approval         VARCHAR(128),
  external_id      VARCHAR(255),
  result           VARCHAR(1000),
  created_at       TIMESTAMPTZ(3) NOT NULL,
  updated_at       TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_protected_operation_key ON protected_operation (company_id, operation_key);
CREATE INDEX idx_protected_operation_task ON protected_operation (company_id, task_id, created_at DESC);

ALTER TABLE protected_operation ENABLE ROW LEVEL SECURITY;
ALTER TABLE protected_operation FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant ON protected_operation
  USING      (company_id = current_setting('app.company_id', true))
  WITH CHECK (company_id = current_setting('app.company_id', true));
