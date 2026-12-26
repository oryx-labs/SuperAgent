-- Open API tokens: long-lived credentials for external callers, acting as the user they are bound to.
-- Platform table (no row-level security): authentication finds the token by hash and names the company itself.
CREATE TABLE api_access_token (
  id           VARCHAR(64)    NOT NULL PRIMARY KEY,
  company_id   VARCHAR(64)    NOT NULL,
  name         VARCHAR(128)   NOT NULL,
  token_hash   VARCHAR(64)    NOT NULL,
  prefix       VARCHAR(32)    NOT NULL,
  user_id      VARCHAR(64)    NOT NULL,
  created_by   VARCHAR(128),
  created_at   TIMESTAMPTZ(3) NOT NULL,
  expires_at   TIMESTAMPTZ(3),
  revoked_at   TIMESTAMPTZ(3),
  last_used_at TIMESTAMPTZ(3),
  CONSTRAINT uk_api_access_token_hash UNIQUE (token_hash)
);

CREATE INDEX idx_api_access_token_company ON api_access_token (company_id, created_at);
