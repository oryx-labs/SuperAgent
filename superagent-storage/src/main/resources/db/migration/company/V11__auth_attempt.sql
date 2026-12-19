-- Failed sign-in attempts and locks (password sign-in, second factor), company-wide so every router counts and locks
-- the same (docs/prd/superagent-cluster.html §13). failures: the failure instants in the current window, as epoch
-- milliseconds, comma-separated.

CREATE TABLE auth_attempt (
  company_id   VARCHAR(64)  NOT NULL,
  kind         VARCHAR(16)  NOT NULL,   -- password / mfa
  subject      VARCHAR(255) NOT NULL,   -- username (password) / user id (mfa)
  failures     TEXT         NOT NULL DEFAULT '',
  locked_until TIMESTAMPTZ(3),
  updated_at   TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, kind, subject)
);

ALTER TABLE auth_attempt ENABLE ROW LEVEL SECURITY;
ALTER TABLE auth_attempt FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant ON auth_attempt
  USING      (company_id = current_setting('app.company_id', true))
  WITH CHECK (company_id = current_setting('app.company_id', true));
