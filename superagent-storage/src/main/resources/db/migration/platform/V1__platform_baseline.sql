-- OryxWork platform schema baseline (PostgreSQL 16+): what spans companies.
--
-- Holds the companies themselves and other cross-company data (shared Worker registry, price catalog, ...).
-- Every company's own data is in the company set below, in the same database.
-- Timestamps are TIMESTAMPTZ (sessions run in UTC); flags are BOOLEAN. Indexes are created after their table.
--
-- Frozen once merged: later changes go in V2__..., V3__...

-- JdbcCompanyStore: one row per company. data_key_cipher is the company's data key, wrapped by the master key.
CREATE TABLE company (
  id                VARCHAR(64)  NOT NULL PRIMARY KEY,
  name              VARCHAR(255) NOT NULL,
  enabled           BOOLEAN      NOT NULL,
  data_key_cipher   TEXT,
  max_users         INT,
  max_running_tasks INT,
  monthly_tokens    BIGINT,
  owner_user_id     VARCHAR(64),
  created_at        TIMESTAMPTZ(3) NOT NULL,
  updated_at        TIMESTAMPTZ(3) NOT NULL
);

-- PgVerificationStore: SMS sign-in codes. Platform-wide: a code is issued before the person is known to any company.
CREATE TABLE verification_code (
  id           VARCHAR(64)  NOT NULL PRIMARY KEY,
  phone        VARCHAR(32)  NOT NULL,
  ip           VARCHAR(64)  NOT NULL,
  code_hash    VARCHAR(128) NOT NULL,
  expires_at   TIMESTAMPTZ(3) NOT NULL,
  used         BOOLEAN      NOT NULL DEFAULT FALSE,
  failures     INT          NOT NULL DEFAULT 0,
  locked_until TIMESTAMPTZ(3),
  created_at   TIMESTAMPTZ(3) NOT NULL
);
CREATE INDEX idx_vcode_phone ON verification_code (phone, created_at);
CREATE INDEX idx_vcode_ip ON verification_code (ip, created_at);

-- JdbcWorkerStore: the platform's Workers and the company's registration tokens. Workers connect to the control
-- plane, so these live in the platform database even when a company has its own.
CREATE TABLE worker (
  id           VARCHAR(64)  NOT NULL PRIMARY KEY,
  kind         VARCHAR(16)  NOT NULL,
  company_id   VARCHAR(64),
  owner_id     VARCHAR(128),
  name         VARCHAR(128) NOT NULL,
  credential   VARCHAR(255) NOT NULL,
  isolation    VARCHAR(32)  NOT NULL,
  capacity     INTEGER      NOT NULL,
  state        VARCHAR(16)  NOT NULL,
  version      VARCHAR(64),
  info         TEXT,
  options      TEXT,
  last_seen_at TIMESTAMPTZ(3),
  created_at   TIMESTAMPTZ(3) NOT NULL,
  CONSTRAINT uk_worker_credential UNIQUE (credential)
);

CREATE TABLE worker_registration_token (
  id           VARCHAR(64)  NOT NULL PRIMARY KEY,
  company_id   VARCHAR(64)  NOT NULL,
  name         VARCHAR(128) NOT NULL,
  token_hash   VARCHAR(64)  NOT NULL,
  disabled     BOOLEAN      NOT NULL DEFAULT FALSE,
  created_by   VARCHAR(128) NOT NULL,
  created_at   TIMESTAMPTZ(3) NOT NULL,
  last_used_at TIMESTAMPTZ(3),
  CONSTRAINT uk_worker_registration_token_hash UNIQUE (token_hash)
);
