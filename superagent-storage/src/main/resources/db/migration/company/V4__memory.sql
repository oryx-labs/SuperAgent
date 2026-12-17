-- Semantics: one memory model for every scope. A fact is one line worth keeping (preference, convention, gotcha, task
-- context); a summary is what a fresh session is injected with, generated from the active facts; an event is the audit
-- of what a model or a person did to them. Agent, task and project memories differ only by scope and scope_id.

CREATE TABLE memory_fact (
  company_id   VARCHAR(64)  NOT NULL,
  id           VARCHAR(64)  NOT NULL,
  scope        VARCHAR(16)  NOT NULL,   -- AGENT / TASK / PROJECT
  scope_id     VARCHAR(64)  NOT NULL,   -- agent_id / task_id / project_id
  category     VARCHAR(36)  NOT NULL,   -- 项目理解 / 用户偏好 / 工作约定 / 踩过的坑 / ...
  text         VARCHAR(500) NOT NULL,
  status       VARCHAR(16)  NOT NULL,   -- ACTIVE / SUPERSEDED / DELETED
  source_ref   VARCHAR(255),            -- file:... / chat:... / task:... / manual:...
  confidence   DOUBLE PRECISION NOT NULL DEFAULT 0.5,
  pinned       BOOLEAN      NOT NULL DEFAULT FALSE,  -- a person wrote it: the model may neither rewrite nor drop it
  created_by   VARCHAR(128) NOT NULL,   -- model / user id
  updated_by   VARCHAR(128),
  created_at   TIMESTAMPTZ(3) NOT NULL,
  updated_at   TIMESTAMPTZ(3) NOT NULL,
  last_used_at TIMESTAMPTZ(3),
  use_count    INTEGER      NOT NULL DEFAULT 0,
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_memory_fact_scope ON memory_fact (company_id, scope, scope_id, status);
CREATE INDEX idx_memory_fact_source ON memory_fact (company_id, source_ref);

CREATE TABLE memory_summary (
  company_id VARCHAR(64) NOT NULL,
  scope      VARCHAR(16) NOT NULL,
  scope_id   VARCHAR(64) NOT NULL,
  text       TEXT        NOT NULL,
  updated_at TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, scope, scope_id)
);

CREATE TABLE memory_event (
  company_id  VARCHAR(64)  NOT NULL,
  id          VARCHAR(64)  NOT NULL,
  scope       VARCHAR(16)  NOT NULL,
  scope_id    VARCHAR(64)  NOT NULL,
  fact_id     VARCHAR(64),
  action      VARCHAR(16)  NOT NULL,   -- ADD / UPDATE / DELETE / SUPERSEDE / PROMOTE / FORGET / DISTILL
  before_text VARCHAR(500),
  after_text  VARCHAR(500),
  actor       VARCHAR(128) NOT NULL,
  reason      VARCHAR(255),
  created_at  TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_memory_event_scope ON memory_event (company_id, scope, scope_id, created_at);

-- Made after V2 ran its loop, so each states its own policy: all three are company data.
ALTER TABLE memory_fact    ENABLE ROW LEVEL SECURITY;
ALTER TABLE memory_fact    FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant ON memory_fact
  USING      (company_id = current_setting('app.company_id', true))
  WITH CHECK (company_id = current_setting('app.company_id', true));

ALTER TABLE memory_summary ENABLE ROW LEVEL SECURITY;
ALTER TABLE memory_summary FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant ON memory_summary
  USING      (company_id = current_setting('app.company_id', true))
  WITH CHECK (company_id = current_setting('app.company_id', true));

ALTER TABLE memory_event   ENABLE ROW LEVEL SECURITY;
ALTER TABLE memory_event   FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant ON memory_event
  USING      (company_id = current_setting('app.company_id', true))
  WITH CHECK (company_id = current_setting('app.company_id', true));

-- Session bookkeeping of an agent's CLI conversation (which model the current session talks to, how many turns in a
-- row failed, up to when the conversation has been distilled). Not memory: it goes away with the agent.
CREATE TABLE agent_session_state (
  company_id       VARCHAR(64)   NOT NULL,
  agent_id         VARCHAR(64)   NOT NULL,
  summarized_until TIMESTAMPTZ(3),
  last_model       VARCHAR(128),
  session_failures INTEGER       NOT NULL DEFAULT 0,
  updated_at       TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, agent_id)
) WITH (fillfactor = 70);

ALTER TABLE agent_session_state ENABLE ROW LEVEL SECURITY;
ALTER TABLE agent_session_state FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant ON agent_session_state
  USING      (company_id = current_setting('app.company_id', true))
  WITH CHECK (company_id = current_setting('app.company_id', true));
