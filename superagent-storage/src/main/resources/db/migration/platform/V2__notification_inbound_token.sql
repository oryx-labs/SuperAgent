-- JdbcInboundTokenStore: an address a company's monitoring system pushes alerts to.
--
-- Platform table (no company policy) because the caller has no session: the token itself says which company the
-- alert belongs to. Only the token's hash is kept; the plaintext is shown once when it is issued.

CREATE TABLE notification_inbound_token (
  id           VARCHAR(64)  NOT NULL PRIMARY KEY,
  company_id   VARCHAR(64)  NOT NULL,
  name         VARCHAR(128) NOT NULL,
  token_hash   VARCHAR(64)  NOT NULL,
  disabled     BOOLEAN      NOT NULL DEFAULT FALSE,
  created_by   VARCHAR(128) NOT NULL,
  created_at   TIMESTAMPTZ(3) NOT NULL,
  last_used_at TIMESTAMPTZ(3),
  CONSTRAINT uk_inbound_token_hash UNIQUE (token_hash)
);
CREATE INDEX idx_inbound_token_company ON notification_inbound_token (company_id, created_at);
