-- Scope-change proposals drafted by the project SuperAgent for stuck requirements: the proposed title and
-- description wait for the owner to accept or keep the current scope. Kept per company with row-level security.

CREATE TABLE requirement_scope_proposal (
  company_id   VARCHAR(64)  NOT NULL,
  id           VARCHAR(64)  NOT NULL,
  scope_id     VARCHAR(64)  NOT NULL,
  req_ref      VARCHAR(255) NOT NULL,
  title        VARCHAR(500) NOT NULL,
  description  TEXT,
  reason       TEXT,
  status       VARCHAR(16)  NOT NULL,
  proposed_by  VARCHAR(255) NOT NULL DEFAULT '',
  created_at   TIMESTAMPTZ(3) NOT NULL,
  decided_at   TIMESTAMPTZ(3),
  decided_by   VARCHAR(255),
  note         TEXT,
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_req_scope_proposal_req ON requirement_scope_proposal (company_id, scope_id, req_ref, created_at DESC);

ALTER TABLE requirement_scope_proposal ENABLE ROW LEVEL SECURITY;
ALTER TABLE requirement_scope_proposal FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant ON requirement_scope_proposal
  USING      (company_id = current_setting('app.company_id', true))
  WITH CHECK (company_id = current_setting('app.company_id', true));
