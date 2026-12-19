-- The model gateway's rate and concurrency counters, company-wide so every router counts and limits the same
-- (docs/prd/superagent-cluster.html §13): requests per fixed minute window, and the calls in flight.

CREATE TABLE gateway_window (
  company_id    VARCHAR(64)  NOT NULL,
  scope_key     VARCHAR(255) NOT NULL,   -- 'c' (the company) / 'u:<user id>'
  window_minute BIGINT       NOT NULL,   -- epoch seconds / 60
  count         INTEGER      NOT NULL,
  PRIMARY KEY (company_id, scope_key, window_minute)
);

CREATE TABLE gateway_call (
  company_id VARCHAR(64)  NOT NULL,
  call_id    VARCHAR(128) NOT NULL,
  user_id    VARCHAR(128) NOT NULL,
  started_at TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, call_id)
);
CREATE INDEX idx_gateway_call_started ON gateway_call (company_id, started_at);

ALTER TABLE gateway_window ENABLE ROW LEVEL SECURITY;
ALTER TABLE gateway_window FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant ON gateway_window
  USING      (company_id = current_setting('app.company_id', true))
  WITH CHECK (company_id = current_setting('app.company_id', true));

ALTER TABLE gateway_call ENABLE ROW LEVEL SECURITY;
ALTER TABLE gateway_call FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant ON gateway_call
  USING      (company_id = current_setting('app.company_id', true))
  WITH CHECK (company_id = current_setting('app.company_id', true));
