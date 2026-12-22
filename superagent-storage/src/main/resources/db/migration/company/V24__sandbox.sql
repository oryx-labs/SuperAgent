-- Persistent sandboxes (docs/superagent-runtime-isolation.html §16 "常驻沙箱"): one per employee (personal) and one
-- per project (project), used when the deployment runs strong isolation (docker / gvisor / microvm).
-- A sandbox is fixed to one Worker; its container and volumes are made on first use and kept when stopped.

CREATE TABLE sandbox (
  company_id     VARCHAR(64)   NOT NULL,
  id             VARCHAR(64)   NOT NULL,
  kind           VARCHAR(16)   NOT NULL,
  owner_id       VARCHAR(128)  NOT NULL,
  worker_id      VARCHAR(64),
  isolation      VARCHAR(16),
  status         VARCHAR(16)   NOT NULL,
  container_ref  VARCHAR(200),
  volume_ref     VARCHAR(300),
  last_used_at   TIMESTAMPTZ(3),
  last_started_at TIMESTAMPTZ(3),
  stopped_at     TIMESTAMPTZ(3),
  created_at     TIMESTAMPTZ(3) NOT NULL,
  updated_at     TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id),
  UNIQUE (company_id, kind, owner_id)
);
CREATE INDEX idx_sandbox_worker ON sandbox (company_id, worker_id);

CREATE TABLE sandbox_usage (
  company_id      VARCHAR(64)   NOT NULL,
  sandbox_id      VARCHAR(64)   NOT NULL,
  day             DATE          NOT NULL,
  running_seconds BIGINT        NOT NULL DEFAULT 0,
  disk_mb         BIGINT        NOT NULL DEFAULT 0,
  updated_at      TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, sandbox_id, day)
);

ALTER TABLE sandbox ENABLE ROW LEVEL SECURITY;
ALTER TABLE sandbox FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant ON sandbox
  USING      (company_id = current_setting('app.company_id', true))
  WITH CHECK (company_id = current_setting('app.company_id', true));

ALTER TABLE sandbox_usage ENABLE ROW LEVEL SECURITY;
ALTER TABLE sandbox_usage FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant ON sandbox_usage
  USING      (company_id = current_setting('app.company_id', true))
  WITH CHECK (company_id = current_setting('app.company_id', true));
