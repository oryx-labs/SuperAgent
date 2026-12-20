-- Authorization (docs/superagent-permission.html): each company's permission source, built-in rules and synced groups.
-- Company-scoped: every row carries company_id and row-level security keeps companies apart.

CREATE TABLE permission_provider_config (
  company_id           VARCHAR(64)   NOT NULL PRIMARY KEY,
  mode                 VARCHAR(16)   NOT NULL DEFAULT 'BUILTIN',
  endpoint             VARCHAR(1024),
  auth_type            VARCHAR(32)   NOT NULL DEFAULT 'NONE',
  secret_cipher        TEXT,
  timeout_ms           INTEGER       NOT NULL DEFAULT 2000,
  cache_ttl_ms         INTEGER       NOT NULL DEFAULT 30000,
  allow_private        BOOLEAN       NOT NULL DEFAULT FALSE,
  subject_mapping_json TEXT,
  updated_by           VARCHAR(128),
  updated_at           TIMESTAMPTZ(3) NOT NULL
);

CREATE TABLE permission_rule (
  company_id    VARCHAR(64)   NOT NULL,
  id            VARCHAR(64)   NOT NULL,
  resource_type VARCHAR(64)   NOT NULL,
  action        VARCHAR(32)   NOT NULL DEFAULT '*',
  resource_id   VARCHAR(200)  NOT NULL,
  subject_type  VARCHAR(16)   NOT NULL,
  subject_id    VARCHAR(128)  NOT NULL DEFAULT '',
  effect        VARCHAR(8)    NOT NULL,
  created_by    VARCHAR(128),
  created_at    TIMESTAMPTZ(3) NOT NULL,
  updated_at    TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_permission_rule_resource ON permission_rule (company_id, resource_type, resource_id);

CREATE TABLE permission_group (
  company_id  VARCHAR(64)   NOT NULL,
  id          VARCHAR(64)   NOT NULL,
  source      VARCHAR(32)   NOT NULL,
  external_id VARCHAR(255)  NOT NULL,
  name        VARCHAR(255)  NOT NULL,
  synced_at   TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id),
  UNIQUE (company_id, source, external_id)
);

CREATE TABLE permission_group_member (
  company_id VARCHAR(64)   NOT NULL,
  group_id   VARCHAR(64)   NOT NULL,
  user_id    VARCHAR(64)   NOT NULL,
  synced_at  TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, group_id, user_id)
);
CREATE INDEX idx_permission_group_member_user ON permission_group_member (company_id, user_id);

ALTER TABLE permission_provider_config ENABLE ROW LEVEL SECURITY;
ALTER TABLE permission_provider_config FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant ON permission_provider_config
  USING      (company_id = current_setting('app.company_id', true))
  WITH CHECK (company_id = current_setting('app.company_id', true));

ALTER TABLE permission_rule ENABLE ROW LEVEL SECURITY;
ALTER TABLE permission_rule FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant ON permission_rule
  USING      (company_id = current_setting('app.company_id', true))
  WITH CHECK (company_id = current_setting('app.company_id', true));

ALTER TABLE permission_group ENABLE ROW LEVEL SECURITY;
ALTER TABLE permission_group FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant ON permission_group
  USING      (company_id = current_setting('app.company_id', true))
  WITH CHECK (company_id = current_setting('app.company_id', true));

ALTER TABLE permission_group_member ENABLE ROW LEVEL SECURITY;
ALTER TABLE permission_group_member FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant ON permission_group_member
  USING      (company_id = current_setting('app.company_id', true))
  WITH CHECK (company_id = current_setting('app.company_id', true));
