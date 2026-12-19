-- Chat turns running right now, across the cluster's routers (docs/prd/superagent-cluster.html §7). The router running
-- a turn writes its row and its events; any router reads them to answer /live, /live/stream and /replying, and to
-- find the router a stop is passed on to. The row stays a short while after the turn ends (cleanup drops it) so a
-- reconnecting page can replay.

CREATE TABLE live_turn (
  company_id VARCHAR(64)  NOT NULL,
  session_id VARCHAR(64)  NOT NULL,
  agent_id   VARCHAR(64)  NOT NULL DEFAULT '',
  owner_node VARCHAR(128) NOT NULL,
  user_id    VARCHAR(128),
  by_name    VARCHAR(255),
  state      VARCHAR(16)  NOT NULL,              -- running / done
  text       TEXT         NOT NULL DEFAULT '',
  activity   VARCHAR(255),
  started_at TIMESTAMPTZ(3) NOT NULL,
  updated_at TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, session_id)
);
CREATE INDEX idx_live_turn_agent ON live_turn (company_id, agent_id) WHERE state = 'running';

CREATE TABLE live_event (
  company_id VARCHAR(64) NOT NULL,
  session_id VARCHAR(64) NOT NULL,
  seq        BIGINT      NOT NULL,
  type       VARCHAR(32) NOT NULL,
  payload    TEXT,
  created_at TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, session_id, seq)
);

ALTER TABLE live_turn ENABLE ROW LEVEL SECURITY;
ALTER TABLE live_turn FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant ON live_turn
  USING      (company_id = current_setting('app.company_id', true))
  WITH CHECK (company_id = current_setting('app.company_id', true));

ALTER TABLE live_event ENABLE ROW LEVEL SECURITY;
ALTER TABLE live_event FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant ON live_event
  USING      (company_id = current_setting('app.company_id', true))
  WITH CHECK (company_id = current_setting('app.company_id', true));
