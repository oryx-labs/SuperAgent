-- Long-lived tokens (lwp_…) an employee makes on "My computer" to connect their own computers as personal Workers.
-- A token works for more than one computer and until its owner deletes it; only its hash is kept.
-- Found by hash alone before its company is known, like the binding codes it replaces: no row-level security here.
CREATE TABLE personal_worker_token (
  id           VARCHAR(64)  NOT NULL PRIMARY KEY,
  company_id   VARCHAR(64)  NOT NULL,
  user_id      VARCHAR(128) NOT NULL,
  name         VARCHAR(128) NOT NULL,
  token_hash   VARCHAR(64)  NOT NULL UNIQUE,
  created_at   TIMESTAMPTZ(3) NOT NULL,
  last_used_at TIMESTAMPTZ(3)
);
CREATE INDEX idx_personal_worker_token_user ON personal_worker_token (company_id, user_id);
DROP TABLE IF EXISTS worker_binding_code;
