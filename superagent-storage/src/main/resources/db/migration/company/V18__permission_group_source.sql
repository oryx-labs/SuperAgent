-- Permission follow-ups (docs/superagent-permission.html §4.2): directories (SCIM 2.0 / LDAP) the company syncs
-- external groups from. The groups themselves live in permission_group / permission_group_member with source
-- "scim:<id>" or "ldap:<id>", like the ones an identity provider reports at sign-in.

CREATE TABLE permission_group_source (
  company_id    VARCHAR(64)   NOT NULL,
  id            VARCHAR(64)   NOT NULL,
  kind          VARCHAR(16)   NOT NULL,
  enabled       BOOLEAN       NOT NULL DEFAULT TRUE,
  endpoint      VARCHAR(1024) NOT NULL,
  config_json   TEXT,
  secret_cipher TEXT,
  sync_minutes  INTEGER       NOT NULL DEFAULT 60,
  last_sync_at  TIMESTAMPTZ(3),
  last_status   VARCHAR(16),
  last_error    TEXT,
  updated_by    VARCHAR(128),
  updated_at    TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id)
);

ALTER TABLE permission_group_source ENABLE ROW LEVEL SECURITY;
ALTER TABLE permission_group_source FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant ON permission_group_source
  USING      (company_id = current_setting('app.company_id', true))
  WITH CHECK (company_id = current_setting('app.company_id', true));
