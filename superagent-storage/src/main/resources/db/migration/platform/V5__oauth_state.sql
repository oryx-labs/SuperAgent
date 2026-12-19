-- One-time OAuth / SSO handshake states, shared by every router so a callback that lands on any of them finds the
-- state (docs/prd/superagent-cluster.html §13). Platform-wide, no row-level security: the callback arrives signed out,
-- before any company is known, and the row names the company; the random state itself is the capability.

CREATE TABLE oauth_state (
  state      VARCHAR(128) NOT NULL PRIMARY KEY,
  kind       VARCHAR(32)  NOT NULL,   -- sso / knowledge / connector
  company_id VARCHAR(64)  NOT NULL,
  payload    TEXT         NOT NULL,   -- the handshake's own fields, as JSON
  expires_at TIMESTAMPTZ(3) NOT NULL,
  created_at TIMESTAMPTZ(3) NOT NULL
);
CREATE INDEX idx_oauth_state_expires ON oauth_state (expires_at);
