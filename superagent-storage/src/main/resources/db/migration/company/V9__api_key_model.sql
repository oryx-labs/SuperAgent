-- The models each API key listed when it was last read (a key was added, changed, enabled or removed): the company's
-- available-models record. The Models page shows availability from here; nothing is probed at startup.

CREATE TABLE api_key_model (
  company_id VARCHAR(64)  NOT NULL,
  key_id     VARCHAR(64)  NOT NULL,
  model_id   VARCHAR(255) NOT NULL,
  cli        VARCHAR(64)  NOT NULL,
  source     VARCHAR(32)  NOT NULL,
  PRIMARY KEY (company_id, key_id, model_id, source)
);
CREATE INDEX idx_api_key_model_key ON api_key_model (company_id, key_id);

ALTER TABLE api_key_model ENABLE ROW LEVEL SECURITY;
ALTER TABLE api_key_model FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant ON api_key_model
  USING      (company_id = current_setting('app.company_id', true))
  WITH CHECK (company_id = current_setting('app.company_id', true));
