-- Internal gateway keys: one active key per person (company + user), long-lived until rotated or revoked. Only the
-- hash is kept; rotated and revoked keys stay as rows for audit.

CREATE TABLE gateway_user_key (
  company_id   VARCHAR(64)   NOT NULL,
  id           VARCHAR(64)   NOT NULL,
  user_id      VARCHAR(64)   NOT NULL,
  key_hash     VARCHAR(64)   NOT NULL,
  created_at   TIMESTAMPTZ(3) NOT NULL,
  rotated_at   TIMESTAMPTZ(3),
  revoked_at   TIMESTAMPTZ(3),
  last_used_at TIMESTAMPTZ(3),
  PRIMARY KEY (company_id, id)
);
CREATE UNIQUE INDEX uq_gateway_user_key_hash ON gateway_user_key (company_id, key_hash);
CREATE UNIQUE INDEX uq_gateway_user_key_active ON gateway_user_key (company_id, user_id) WHERE revoked_at IS NULL;
CREATE INDEX idx_gateway_user_key_user ON gateway_user_key (company_id, user_id, created_at DESC);

ALTER TABLE gateway_user_key ENABLE ROW LEVEL SECURITY;
ALTER TABLE gateway_user_key FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant ON gateway_user_key
  USING      (company_id = current_setting('app.company_id', true))
  WITH CHECK (company_id = current_setting('app.company_id', true));
