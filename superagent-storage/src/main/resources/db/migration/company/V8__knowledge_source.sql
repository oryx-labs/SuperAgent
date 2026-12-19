-- What the built-in index knows of each source: indexed from its content, by its title only (nothing readable),
-- or failed with the reason. The file and administration pages read it; the reconciler retries failed and missing
-- sources. A source removed from the index has no row here.

CREATE TABLE knowledge_source (
  company_id   VARCHAR(64)   NOT NULL,
  base_id      VARCHAR(64)   NOT NULL,
  source_type  VARCHAR(32)   NOT NULL,
  source_id    VARCHAR(64)   NOT NULL,
  status       VARCHAR(16)   NOT NULL,   -- indexed / name_only / failed
  error        VARCHAR(1024),
  chunks       INTEGER       NOT NULL DEFAULT 0,
  updated_at   TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, base_id, source_type, source_id)
);
CREATE INDEX idx_knowledge_source_type ON knowledge_source (company_id, source_type, status);

ALTER TABLE knowledge_source ENABLE ROW LEVEL SECURITY;
ALTER TABLE knowledge_source FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant ON knowledge_source
  USING      (company_id = current_setting('app.company_id', true))
  WITH CHECK (company_id = current_setting('app.company_id', true));
