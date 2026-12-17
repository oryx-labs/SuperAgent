-- OryxWork company schema baseline (PostgreSQL 16+): every company's data, all in one database.
--
-- Every table carries company_id and every query filters by it; row-level security (V2) makes the database refuse
-- another company's rows even when a query forgets.
-- Timestamps are TIMESTAMPTZ (sessions run in UTC); flags are BOOLEAN; JSON kept as text stays TEXT until a column
-- is queried by field. Indexes are created after their table. Sections follow the storage classes owning the tables.
--
-- Frozen once merged: later changes go in V2__..., V3__...

-- PgUserStore: people in a company. A username is unique in its company regardless of case (Ada is ada), and is
-- kept as typed. A phone number is unique across all companies: sign-in by phone must find one person.
CREATE TABLE app_user (
  company_id           VARCHAR(64)  NOT NULL,
  id                   VARCHAR(64)  NOT NULL,
  username             VARCHAR(190) NOT NULL,
  display_name         VARCHAR(255),
  roles                VARCHAR(512),
  enabled              BOOLEAN      NOT NULL DEFAULT TRUE,
  password_hash        VARCHAR(255),
  phone                VARCHAR(32),
  external_id          VARCHAR(255),
  source               VARCHAR(16)  NOT NULL,
  created_at           TIMESTAMPTZ(3) NOT NULL,
  updated_at           TIMESTAMPTZ(3) NOT NULL,
  must_change_password BOOLEAN      NOT NULL DEFAULT FALSE,
  last_login_method    VARCHAR(32),
  manager_user_id      VARCHAR(64),
  left_at              TIMESTAMPTZ(3),
  email                VARCHAR(190),
  PRIMARY KEY (company_id, id)
);
CREATE UNIQUE INDEX uq_user_username ON app_user (company_id, LOWER(username));
CREATE UNIQUE INDEX uq_user_phone ON app_user (phone);
CREATE INDEX idx_user_external ON app_user (company_id, external_id);
CREATE INDEX idx_user_email ON app_user (company_id, email);

-- PgUserIdentityStore: external (SSO) accounts bound to people. The key is "one identity per person and provider";
-- the unique index is "one person per external account".
CREATE TABLE user_identity (
  company_id   VARCHAR(64)  NOT NULL,
  user_id      VARCHAR(64)  NOT NULL,
  provider     VARCHAR(32)  NOT NULL,
  external_id  VARCHAR(255) NOT NULL,
  display_name VARCHAR(255),
  created_at   TIMESTAMPTZ(3) NOT NULL,
  updated_at   TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, user_id, provider)
);
CREATE UNIQUE INDEX uq_user_identity_external ON user_identity (company_id, provider, external_id);

-- PgMfaStore: a person's second factor; the secret is encrypted by the caller.
CREATE TABLE user_mfa (
  company_id      VARCHAR(64)  NOT NULL,
  user_id         VARCHAR(64)  NOT NULL,
  secret          VARCHAR(512) NOT NULL,
  enabled         BOOLEAN      NOT NULL DEFAULT FALSE,
  recovery_hashes TEXT,
  created_at      TIMESTAMPTZ(3) NOT NULL,
  confirmed_at    TIMESTAMPTZ(3),
  last_counter    BIGINT,
  PRIMARY KEY (company_id, user_id)
);

-- PgApiTokenStore: personal and agent tokens; only their hashes are kept.
CREATE TABLE api_token (
  company_id   VARCHAR(64)  NOT NULL,
  id           VARCHAR(64)  NOT NULL,
  token_hash   VARCHAR(64)  NOT NULL,
  type         VARCHAR(32)  NOT NULL,
  user_id      VARCHAR(64),
  agent_id     VARCHAR(64),
  scopes       VARCHAR(512),
  created_at   TIMESTAMPTZ(3) NOT NULL,
  created_by   VARCHAR(64),
  expires_at   TIMESTAMPTZ(3),
  last_used_at TIMESTAMPTZ(3),
  revoked_at   TIMESTAMPTZ(3),
  PRIMARY KEY (company_id, id)
);
CREATE UNIQUE INDEX uq_api_token_hash ON api_token (company_id, token_hash);
CREATE INDEX idx_api_token_user ON api_token (company_id, user_id);

-- PgInvitationStore: a hashed one-time token and the account it will make. The hash is unique across companies:
-- the link is opened before anyone signs in to a company.
CREATE TABLE invitation (
  company_id   VARCHAR(64)  NOT NULL,
  id           VARCHAR(64)  NOT NULL,
  token_hash   VARCHAR(64)  NOT NULL,
  username     VARCHAR(190) NOT NULL,
  display_name VARCHAR(255),
  phone        VARCHAR(32),
  roles        VARCHAR(512),
  created_by   VARCHAR(64),
  created_at   TIMESTAMPTZ(3) NOT NULL,
  expires_at   TIMESTAMPTZ(3) NOT NULL,
  accepted_at  TIMESTAMPTZ(3),
  accepted_by  VARCHAR(64),
  PRIMARY KEY (company_id, id)
);
CREATE UNIQUE INDEX uq_invitation_hash ON invitation (token_hash);

-- PgOrgStore: the organisation tree, and one row per person per department.
CREATE TABLE org_department (
  company_id      VARCHAR(64)  NOT NULL,
  id              VARCHAR(64)  NOT NULL,
  provider        VARCHAR(32)  NOT NULL,
  external_id     VARCHAR(190) NOT NULL,
  name            VARCHAR(255) NOT NULL,
  parent_id       VARCHAR(64),
  sort_order      INT          NOT NULL DEFAULT 0,
  manager_user_id VARCHAR(64),
  created_at      TIMESTAMPTZ(3) NOT NULL,
  updated_at      TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id)
);
CREATE UNIQUE INDEX uq_org_department_external ON org_department (company_id, provider, external_id);
CREATE INDEX idx_org_department_parent ON org_department (company_id, parent_id);

CREATE TABLE org_member (
  company_id    VARCHAR(64)  NOT NULL,
  user_id       VARCHAR(64)  NOT NULL,
  department_id VARCHAR(64)  NOT NULL,
  is_primary    BOOLEAN      NOT NULL DEFAULT FALSE,
  title         VARCHAR(120),
  updated_at    TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, user_id, department_id)
);
CREATE INDEX idx_org_member_department ON org_member (company_id, department_id);

-- PgOrgSyncConflictStore: directory-sync conflicts; open ones are what the organisation page shows.
CREATE TABLE org_sync_conflict (
  company_id  VARCHAR(64)   NOT NULL,
  id          VARCHAR(64)   NOT NULL,
  provider    VARCHAR(32)   NOT NULL,
  type        VARCHAR(32)   NOT NULL,
  external_id VARCHAR(190),
  name        VARCHAR(255),
  detail      VARCHAR(1024),
  status      VARCHAR(16)   NOT NULL,
  resolution  VARCHAR(32),
  resolved_by VARCHAR(64),
  created_at  TIMESTAMPTZ(3) NOT NULL,
  updated_at  TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_org_sync_conflict_open ON org_sync_conflict (company_id, provider, status);

-- PgOrgSyncEventStore: one row per handled directory event, so a redelivered one is not applied twice.
CREATE TABLE org_sync_event (
  company_id  VARCHAR(64)  NOT NULL,
  provider    VARCHAR(32)  NOT NULL,
  event_id    VARCHAR(190) NOT NULL,
  event_type  VARCHAR(64),
  received_at TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, provider, event_id)
);

-- PgOrgSyncRunStore: log of directory sync runs.
CREATE TABLE org_sync_run (
  company_id  VARCHAR(64) NOT NULL,
  id          VARCHAR(64) NOT NULL,
  provider    VARCHAR(32) NOT NULL,
  started_at  TIMESTAMPTZ(3) NOT NULL,
  finished_at TIMESTAMPTZ(3) NOT NULL,
  status      VARCHAR(16) NOT NULL,
  departments INT         NOT NULL DEFAULT 0,
  added       INT         NOT NULL DEFAULT 0,
  updated     INT         NOT NULL DEFAULT 0,
  disabled    INT         NOT NULL DEFAULT 0,
  error       TEXT,
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_org_sync_run_started ON org_sync_run (company_id, started_at);

-- PgPendingMemberStore: people the directory added and nobody has activated yet.
CREATE TABLE org_pending_member (
  company_id          VARCHAR(64)  NOT NULL,
  id                  VARCHAR(64)  NOT NULL,
  provider            VARCHAR(32)  NOT NULL,
  external_id         VARCHAR(190) NOT NULL,
  name                VARCHAR(255) NOT NULL,
  phone               VARCHAR(40),
  title               VARCHAR(255),
  department_ids      TEXT,
  manager_external_id VARCHAR(190),
  added_at            TIMESTAMPTZ(3) NOT NULL,
  updated_at          TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id)
);
CREATE UNIQUE INDEX uq_org_pending_external ON org_pending_member (company_id, provider, external_id);

-- PgSystemSettingStore: a company's settings, one row per key.
CREATE TABLE system_setting (
  company_id    VARCHAR(64)   NOT NULL,
  setting_key   VARCHAR(128)  NOT NULL,
  setting_value VARCHAR(4096) NOT NULL,
  updated_at    TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, setting_key)
);

-- PgUserQuotaStore: per-person monthly limits, and which usage reminders went out.
CREATE TABLE user_quota (
  company_id  VARCHAR(64)      NOT NULL,
  user_id     VARCHAR(128)     NOT NULL,
  monthly_usd DOUBLE PRECISION NOT NULL,
  PRIMARY KEY (company_id, user_id)
);

CREATE TABLE user_quota_reminder (
  company_id VARCHAR(64)  NOT NULL,
  user_id    VARCHAR(128) NOT NULL,
  month      VARCHAR(7)   NOT NULL,
  percent    INT          NOT NULL,
  PRIMARY KEY (company_id, user_id, month, percent)
);

-- PgAuditEventStore: the company's audit trail.
CREATE TABLE audit_event (
  company_id  VARCHAR(64)   NOT NULL,
  id          VARCHAR(64)   NOT NULL,
  actor       VARCHAR(190)  NOT NULL,
  actor_name  VARCHAR(190),
  actor_type  VARCHAR(32)   NOT NULL,
  action      VARCHAR(64)   NOT NULL,
  target_type VARCHAR(64),
  target_id   VARCHAR(190),
  target_name VARCHAR(190),
  result      VARCHAR(16)   NOT NULL,
  ip          VARCHAR(64),
  user_agent  VARCHAR(512),
  detail      VARCHAR(1024),
  created_at  TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_audit_event_time ON audit_event (company_id, created_at);
CREATE INDEX idx_audit_event_action ON audit_event (company_id, action);

-- PgAgentStore: a company's agents.
CREATE TABLE agent (
  company_id    VARCHAR(64)  NOT NULL,
  id            VARCHAR(64)  NOT NULL,
  name          VARCHAR(255) NOT NULL,
  avatar        VARCHAR(32),
  character_key VARCHAR(64),
  persona       TEXT,
  model         VARCHAR(128),
  status        VARCHAR(32)  NOT NULL,
  owner         VARCHAR(255),
  kind          VARCHAR(16)  NOT NULL,
  created_at    TIMESTAMPTZ(3) NOT NULL,
  updated_at    TIMESTAMPTZ(3) NOT NULL,
  tier          VARCHAR(16),
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_agent_updated ON agent (company_id, updated_at);

-- PgAgentGroupStore: each person's sidebar groups, and which group each agent is in for them.
CREATE TABLE agent_group (
  company_id VARCHAR(64)  NOT NULL,
  user_id    VARCHAR(128) NOT NULL,
  id         VARCHAR(64)  NOT NULL,
  name       VARCHAR(64)  NOT NULL,
  position   INT          NOT NULL,
  created_at TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, user_id, id)
);

CREATE TABLE agent_group_item (
  company_id VARCHAR(64)  NOT NULL,
  user_id    VARCHAR(128) NOT NULL,
  agent_id   VARCHAR(64)  NOT NULL,
  group_id   VARCHAR(64)  NOT NULL,
  PRIMARY KEY (company_id, user_id, agent_id)
);

-- PgAgentMemberStore: who shares an agent; leaving keeps the row inactive.
CREATE TABLE agent_member (
  company_id VARCHAR(64)  NOT NULL,
  agent_id   VARCHAR(64)  NOT NULL,
  username   VARCHAR(128) NOT NULL,
  added_by   VARCHAR(128),
  active     BOOLEAN      NOT NULL,
  created_at TIMESTAMPTZ(3) NOT NULL,
  updated_at TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, agent_id, username)
);
CREATE INDEX idx_member_user ON agent_member (company_id, username);

-- PgAgentInviteStore: invitations to share an agent, answered in the conversation.
CREATE TABLE agent_invite (
  company_id VARCHAR(64)   NOT NULL,
  id         VARCHAR(64)   NOT NULL,
  agent_id   VARCHAR(64)   NOT NULL,
  owner      VARCHAR(190)  NOT NULL,
  usernames  VARCHAR(2048) NOT NULL,
  session_id VARCHAR(64),
  message_id VARCHAR(64),
  status     VARCHAR(16)   NOT NULL,
  created_at TIMESTAMPTZ(3) NOT NULL,
  updated_at TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_invite_agent ON agent_invite (company_id, agent_id, created_at);

-- PgAgentOrderStore: each person's order of agents in the sidebar.
CREATE TABLE agent_sidebar_order (
  company_id VARCHAR(64)  NOT NULL,
  user_id    VARCHAR(128) NOT NULL,
  agent_id   VARCHAR(64)  NOT NULL,
  position   INT          NOT NULL,
  PRIMARY KEY (company_id, user_id, agent_id)
);

-- PgAgentLogStore: the agent run log (kept 30 days and at most so many lines per agent). With
-- superagent.storage.analytics=clickhouse it lives in ClickHouse instead and this table stays empty.
CREATE TABLE agent_log (
  company_id VARCHAR(64)   NOT NULL,
  id         VARCHAR(64)   NOT NULL,
  agent_id   VARCHAR(64)   NOT NULL,
  owner      VARCHAR(255),
  at_time    TIMESTAMPTZ(3) NOT NULL,
  level      VARCHAR(8)    NOT NULL,
  category   VARCHAR(16)   NOT NULL,
  summary    VARCHAR(1024) NOT NULL,
  detail     TEXT,
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_agent_log ON agent_log (company_id, agent_id, at_time);

-- PgChatStore: conversations, their messages, and each turn's run events.
CREATE TABLE chat_session (
  company_id       VARCHAR(64)  NOT NULL,
  id               VARCHAR(64)  NOT NULL,
  title            VARCHAR(255),
  agent_type       VARCHAR(32)  NOT NULL,
  agent_session_id VARCHAR(64),
  workspace_dir    VARCHAR(1024),
  agent_id         VARCHAR(64),
  status           VARCHAR(32)  NOT NULL,
  created_at       TIMESTAMPTZ(3) NOT NULL,
  updated_at       TIMESTAMPTZ(3) NOT NULL,
  model            VARCHAR(128),
  reason           VARCHAR(32),
  cli_restarts     INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_session_updated ON chat_session (company_id, updated_at);
CREATE INDEX idx_session_agent ON chat_session (company_id, agent_id, updated_at);

CREATE TABLE chat_message (
  company_id VARCHAR(64)  NOT NULL,
  id         VARCHAR(64)  NOT NULL,
  session_id VARCHAR(64)  NOT NULL,
  role       VARCHAR(16)  NOT NULL,
  content    TEXT,
  created_at TIMESTAMPTZ(3) NOT NULL,
  author     VARCHAR(128),
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_message_session ON chat_message (company_id, session_id, created_at);

-- Append-only. seq is not unique (it is MAX + 1, and platform notes all carry Long.MAX_VALUE), so the key is its own.
CREATE TABLE agent_event (
  id         BIGINT       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  company_id VARCHAR(64)  NOT NULL,
  session_id VARCHAR(64)  NOT NULL,
  message_id VARCHAR(64),
  seq        BIGINT       NOT NULL,
  type       VARCHAR(32)  NOT NULL,
  payload    TEXT,
  created_at TIMESTAMPTZ(3) NOT NULL
);
CREATE INDEX idx_event_session ON agent_event (company_id, session_id, created_at, seq);
CREATE INDEX idx_event_session_seq ON agent_event (company_id, session_id, seq);

-- PgSuperAgentStateStore: each person's SuperAgent, how far its background queue got and the plan it follows.
CREATE TABLE superagent_state (
  company_id      VARCHAR(64)  NOT NULL,
  owner           VARCHAR(255) NOT NULL,
  agent_id        VARCHAR(64)  NOT NULL,
  processed_until TIMESTAMPTZ(3),
  plan_id         VARCHAR(64),
  plan_status     VARCHAR(16),
  plan_json       TEXT,
  tracked_json    TEXT,
  updated_at      TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, owner)
);

-- PgSuperAgentWorkStore: work a SuperAgent handed out, and what happened to it (append-only).
CREATE TABLE superagent_work (
  company_id  VARCHAR(64)  NOT NULL,
  task_id     VARCHAR(64)  NOT NULL,
  owner       VARCHAR(255) NOT NULL,
  plan_id     VARCHAR(64),
  title       VARCHAR(512) NOT NULL,
  member_id   VARCHAR(64),
  member_name VARCHAR(255),
  status      VARCHAR(32)  NOT NULL,
  summary     TEXT,
  assigned_at TIMESTAMPTZ(3) NOT NULL,
  finished_at TIMESTAMPTZ(3),
  updated_at  TIMESTAMPTZ(3) NOT NULL,
  message_id  VARCHAR(64),
  PRIMARY KEY (company_id, task_id)
);
CREATE INDEX idx_superagent_work_owner ON superagent_work (company_id, owner, assigned_at);

CREATE TABLE superagent_work_event (
  company_id VARCHAR(64)  NOT NULL,
  id         VARCHAR(64)  NOT NULL,
  task_id    VARCHAR(64)  NOT NULL,
  owner      VARCHAR(255) NOT NULL,
  kind       VARCHAR(32)  NOT NULL,
  detail     TEXT,
  at_time    TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_superagent_work_event ON superagent_work_event (company_id, task_id, at_time);

-- JdbcCliSessionStore: which CLI session a conversation continues, per CLI.
CREATE TABLE cli_session (
  company_id     VARCHAR(64)  NOT NULL,
  session_id     VARCHAR(64)  NOT NULL,
  cli            VARCHAR(32)  NOT NULL,
  cli_session_id VARCHAR(255) NOT NULL,
  updated_at     TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, session_id, cli)
);

-- JdbcRunLocationStore: where an agent (per person) or a task runs when it isn't the company default.
CREATE TABLE agent_run_location (
  company_id VARCHAR(64)  NOT NULL,
  user_id    VARCHAR(128) NOT NULL,
  agent_id   VARCHAR(64)  NOT NULL,
  run_on     VARCHAR(16)  NOT NULL,
  PRIMARY KEY (company_id, user_id, agent_id)
);

CREATE TABLE task_run_location (
  company_id VARCHAR(64) NOT NULL,
  task_id    VARCHAR(64) NOT NULL,
  run_on     VARCHAR(16) NOT NULL,
  PRIMARY KEY (company_id, task_id)
);

-- PgTaskStore: tasks, and the last number each company handed out (a counter, so a deleted task's number is never
-- reused). spend is per-task cost in dollars; SQL NULL is not used for it (0 means "nothing yet").
CREATE TABLE task (
  company_id         VARCHAR(64)     NOT NULL,
  id                 VARCHAR(64)     NOT NULL,
  title              VARCHAR(512)    NOT NULL,
  brief              TEXT,
  source             VARCHAR(16)     NOT NULL,
  repo               VARCHAR(512),
  branch             VARCHAR(255),
  flow               VARCHAR(255),
  status             VARCHAR(32)     NOT NULL,
  progress           INT             NOT NULL DEFAULT 0,
  spend              NUMERIC(16,6)   NOT NULL DEFAULT 0,
  model              VARCHAR(128),
  agent_type         VARCHAR(32)     NOT NULL,
  workspace_dir      VARCHAR(1024),
  created_by         VARCHAR(255),
  error              TEXT,
  created_at         TIMESTAMPTZ(3)  NOT NULL,
  started_at         TIMESTAMPTZ(3),
  finished_at        TIMESTAMPTZ(3),
  updated_at         TIMESTAMPTZ(3)  NOT NULL,
  tier               VARCHAR(16),
  assignee_type      VARCHAR(8)      NOT NULL DEFAULT 'AGENT',
  assignee_user_id   VARCHAR(64),
  human_state        VARCHAR(16),
  merge_state        VARCHAR(16)     NOT NULL DEFAULT 'NONE',
  merge_requested_at TIMESTAMPTZ(3),
  merged_by          VARCHAR(64),
  merged_at          TIMESTAMPTZ(3),
  merge_note         TEXT,
  seq                BIGINT,
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_task_created ON task (company_id, created_at);
CREATE INDEX idx_task_assignee ON task (company_id, assignee_user_id, human_state);
CREATE INDEX idx_task_merge ON task (company_id, status, merge_state);
CREATE UNIQUE INDEX uq_task_seq ON task (company_id, seq);

CREATE TABLE task_seq (
  company_id VARCHAR(64) NOT NULL PRIMARY KEY,
  last_seq   BIGINT      NOT NULL
);

-- PgAutomationStore: scheduled and one-off automations, and what each firing did (append-only).
CREATE TABLE automation (
  company_id     VARCHAR(64)  NOT NULL,
  id             VARCHAR(64)  NOT NULL,
  name           VARCHAR(255) NOT NULL,
  prompt         TEXT         NOT NULL,
  type           VARCHAR(16)  NOT NULL,
  cron           VARCHAR(128),
  run_at         TIMESTAMPTZ(3),
  timezone       VARCHAR(64)  NOT NULL,
  model          VARCHAR(128),
  overlap_policy VARCHAR(16)  NOT NULL,
  enabled        BOOLEAN      NOT NULL DEFAULT TRUE,
  source         VARCHAR(16)  NOT NULL,
  owner          VARCHAR(255),
  api_token_hash VARCHAR(128),
  next_run_at    TIMESTAMPTZ(3),
  last_run_at    TIMESTAMPTZ(3),
  last_task_id   VARCHAR(64),
  created_at     TIMESTAMPTZ(3) NOT NULL,
  updated_at     TIMESTAMPTZ(3) NOT NULL,
  tier           VARCHAR(16),
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_automation_next ON automation (company_id, next_run_at);

CREATE TABLE automation_run (
  company_id     VARCHAR(64)  NOT NULL,
  id             VARCHAR(64)  NOT NULL,
  automation_id  VARCHAR(64)  NOT NULL,
  trigger_kind   VARCHAR(16)  NOT NULL,
  task_id        VARCHAR(64),
  skipped_reason VARCHAR(512),
  fired_at       TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_automation_run ON automation_run (company_id, automation_id, fired_at);

-- PgTaskPhaseStore: a task's phases as JSON, and the per-file diffs of its last run (kept apart: reading the phases
-- should not carry the diffs).
CREATE TABLE task_phase (
  company_id  VARCHAR(64)  NOT NULL,
  task_id     VARCHAR(64)  NOT NULL,
  phases_json TEXT         NOT NULL,
  diffs_json  TEXT,
  updated_at  TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, task_id)
);

-- PgTaskRunStateStore: where a task's run stands between attempts, and whether a restart interrupted it.
CREATE TABLE task_run_state (
  company_id       VARCHAR(64) NOT NULL,
  task_id          VARCHAR(64) NOT NULL,
  agent_session_id VARCHAR(64),
  failure_count    INT         NOT NULL DEFAULT 0,
  attempt_count    INT         NOT NULL DEFAULT 0,
  updated_at       TIMESTAMPTZ(3) NOT NULL,
  interrupted      BOOLEAN     NOT NULL DEFAULT FALSE,
  PRIMARY KEY (company_id, task_id)
);

-- PgTaskAgentStore: which agent set each task off, and the conversation and reply it came from.
CREATE TABLE task_agent (
  company_id VARCHAR(64) NOT NULL,
  task_id    VARCHAR(64) NOT NULL,
  agent_id   VARCHAR(64) NOT NULL,
  session_id VARCHAR(64),
  message_id VARCHAR(64),
  created_at TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, task_id)
);
CREATE INDEX idx_task_agent ON task_agent (company_id, agent_id, created_at);

-- JdbcTaskDependencyStore: one row per task and the task it waits for.
CREATE TABLE task_dependency (
  company_id  VARCHAR(64) NOT NULL,
  task_id     VARCHAR(64) NOT NULL,
  depends_on  VARCHAR(64) NOT NULL,
  created_at  TIMESTAMPTZ(3) NOT NULL,
  notified_at TIMESTAMPTZ(3),
  PRIMARY KEY (company_id, task_id, depends_on)
);
CREATE INDEX idx_task_dependency_on ON task_dependency (company_id, depends_on);

-- JdbcTaskLinkStore: a task's parent and the task it continues from; written once.
CREATE TABLE task_link (
  company_id     VARCHAR(64) NOT NULL,
  task_id        VARCHAR(64) NOT NULL,
  parent_id      VARCHAR(64),
  continues_from VARCHAR(64),
  created_at     TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, task_id)
);
CREATE INDEX idx_task_link_parent ON task_link (company_id, parent_id);
CREATE INDEX idx_task_link_from ON task_link (company_id, continues_from);

-- JdbcTaskNoteStore: a task's named notes.
CREATE TABLE task_note (
  company_id VARCHAR(64)  NOT NULL,
  task_id    VARCHAR(64)  NOT NULL,
  name       VARCHAR(128) NOT NULL,
  content    TEXT         NOT NULL,
  created_at TIMESTAMPTZ(3) NOT NULL,
  updated_at TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, task_id, name)
);

-- JdbcTaskTagStore: a task's tags, newline-separated in one row.
CREATE TABLE task_tag (
  company_id VARCHAR(64) NOT NULL,
  task_id    VARCHAR(64) NOT NULL,
  tags       TEXT        NOT NULL,
  updated_at TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, task_id)
);

-- JdbcTaskModelChoiceStore: how a task's model was chosen, one row per decision; only ever appended.
CREATE TABLE task_model_choice (
  company_id VARCHAR(64)  NOT NULL,
  task_id    VARCHAR(64)  NOT NULL,
  seq        INT          NOT NULL,
  decided_by VARCHAR(16)  NOT NULL,
  difficulty VARCHAR(16),
  tier       VARCHAR(16),
  model      VARCHAR(128),
  cli        VARCHAR(32),
  judge      VARCHAR(128),
  candidates TEXT,
  reasoning  TEXT,
  created_at TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, task_id, seq)
);

-- JdbcTaskTurnRunStore: a task's turn running on a Worker, one row per task while the turn runs.
CREATE TABLE task_turn_run (
  company_id   VARCHAR(64)  NOT NULL,
  task_id      VARCHAR(64)  NOT NULL,
  message_id   VARCHAR(64)  NOT NULL,
  run_key      VARCHAR(128) NOT NULL,
  worker       VARCHAR(64)  NOT NULL,
  step         VARCHAR(128),
  session_id   VARCHAR(64),
  mcp_hash     VARCHAR(64),
  gateway_hash VARCHAR(64),
  started_at   TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, task_id)
);
CREATE INDEX idx_task_turn_run_key ON task_turn_run (company_id, run_key);

-- PgProjectStore: projects and who is in each; leaving a project keeps the member row inactive.
CREATE TABLE project (
  company_id  VARCHAR(64)  NOT NULL,
  id          VARCHAR(64)  NOT NULL,
  name        VARCHAR(255) NOT NULL,
  description TEXT,
  owner       VARCHAR(128) NOT NULL,
  status      VARCHAR(16)  NOT NULL,
  created_at  TIMESTAMPTZ(3) NOT NULL,
  updated_at  TIMESTAMPTZ(3) NOT NULL,
  archived_at TIMESTAMPTZ(3),
  PRIMARY KEY (company_id, id)
);

CREATE TABLE project_member (
  company_id VARCHAR(64)  NOT NULL,
  project_id VARCHAR(64)  NOT NULL,
  username   VARCHAR(128) NOT NULL,
  added_by   VARCHAR(128),
  active     BOOLEAN      NOT NULL,
  role       VARCHAR(16)  NOT NULL DEFAULT 'MEMBER',
  created_at TIMESTAMPTZ(3) NOT NULL,
  updated_at TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, project_id, username)
);
CREATE INDEX idx_project_member_user ON project_member (company_id, username);

-- PgProjectItemStore: which project an item belongs to; an item is in at most one project (empty = taken out).
CREATE TABLE project_item (
  company_id VARCHAR(64) NOT NULL,
  kind       VARCHAR(16) NOT NULL,
  item_id    VARCHAR(64) NOT NULL,
  project_id VARCHAR(64) NOT NULL,
  updated_at TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, kind, item_id)
);
CREATE INDEX idx_project_item_project ON project_item (company_id, project_id, kind);

-- PgProjectFolderStore: a project's folder tree and where each file is mounted inside it.
CREATE TABLE project_folder (
  company_id VARCHAR(64)  NOT NULL,
  id         VARCHAR(64)  NOT NULL,
  project_id VARCHAR(64)  NOT NULL,
  name       VARCHAR(255) NOT NULL,
  parent_id  VARCHAR(64)  NOT NULL DEFAULT '',
  deleted    BOOLEAN      NOT NULL DEFAULT FALSE,
  created_at TIMESTAMPTZ(3) NOT NULL,
  updated_at TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_project_folder_project ON project_folder (company_id, project_id);

CREATE TABLE project_file_placement (
  company_id VARCHAR(64)  NOT NULL,
  project_id VARCHAR(64)  NOT NULL,
  file_id    VARCHAR(64)  NOT NULL,
  folder_id  VARCHAR(64)  NOT NULL DEFAULT '',
  placed_by  VARCHAR(128),
  updated_at TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, project_id, file_id)
);
CREATE INDEX idx_project_file_placement_file ON project_file_placement (company_id, file_id);

-- PgProjectContextStore: repositories, the brief and the memory entries of a project.
CREATE TABLE project_repo (
  company_id     VARCHAR(64)  NOT NULL,
  id             VARCHAR(64)  NOT NULL,
  project_id     VARCHAR(64)  NOT NULL,
  name           VARCHAR(255) NOT NULL,
  location       TEXT,
  default_branch VARCHAR(255),
  delivery       VARCHAR(32),
  purpose        TEXT,
  position       INTEGER      NOT NULL DEFAULT 0,
  created_at     TIMESTAMPTZ(3) NOT NULL,
  updated_at     TIMESTAMPTZ(3) NOT NULL,
  updated_by     VARCHAR(128),
  agent_id       VARCHAR(64),
  session_id     VARCHAR(64),
  task_id        VARCHAR(64),
  merge_role     VARCHAR(32),
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_project_repo_project ON project_repo (company_id, project_id);

CREATE TABLE project_brief (
  company_id VARCHAR(64) NOT NULL,
  project_id VARCHAR(64) NOT NULL,
  goal       TEXT,
  background TEXT,
  norms      TEXT,
  glossary   TEXT,
  updated_by VARCHAR(128),
  updated_at TIMESTAMPTZ(3) NOT NULL,
  agent_id   VARCHAR(64),
  session_id VARCHAR(64),
  task_id    VARCHAR(64),
  PRIMARY KEY (company_id, project_id)
);


-- PgProjectDepartmentStore: which departments may read a project.
CREATE TABLE project_department (
  company_id    VARCHAR(64) NOT NULL,
  project_id    VARCHAR(64) NOT NULL,
  department_id VARCHAR(64) NOT NULL,
  PRIMARY KEY (company_id, project_id, department_id)
);

-- JdbcProjectRepoPathStore: each member's own checkout of a project repository.
CREATE TABLE project_repo_path (
  company_id  VARCHAR(64)   NOT NULL,
  project_id  VARCHAR(64)   NOT NULL,
  repo_id     VARCHAR(64)   NOT NULL,
  user_id     VARCHAR(128)  NOT NULL,
  path        VARCHAR(1024) NOT NULL,
  updated_at  TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, repo_id, user_id)
);
CREATE INDEX idx_repo_path_project ON project_repo_path (company_id, project_id, user_id);

-- PgRequirementStore: built-in requirements, their per-scope number counters and the project bindings.
CREATE TABLE requirement (
  company_id  VARCHAR(64)  NOT NULL,
  id          VARCHAR(64)  NOT NULL,
  project_id  VARCHAR(64),
  scope_id    VARCHAR(64)  NOT NULL,
  number      INTEGER      NOT NULL,
  title       VARCHAR(500) NOT NULL,
  description TEXT,
  page_prd    TEXT,
  priority    VARCHAR(8)   NOT NULL,
  sort_order  INTEGER      NOT NULL DEFAULT 0,
  status      VARCHAR(16)  NOT NULL,
  needs_you   VARCHAR(16),
  needs_note  TEXT,
  approved    BOOLEAN      NOT NULL,
  origin      VARCHAR(16)  NOT NULL,
  owner       VARCHAR(255) NOT NULL,
  created_by  VARCHAR(255),
  deleted     BOOLEAN      NOT NULL DEFAULT FALSE,
  created_at  TIMESTAMPTZ(3) NOT NULL,
  updated_at  TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id),
  CONSTRAINT uk_req_number UNIQUE (company_id, scope_id, number)
);
CREATE INDEX idx_req_project ON requirement (company_id, scope_id, status);

CREATE TABLE requirement_pool_sequence (
  company_id  VARCHAR(64) NOT NULL PRIMARY KEY,
  next_number INTEGER     NOT NULL
);

CREATE TABLE requirement_binding (
  company_id          VARCHAR(64)  NOT NULL,
  project_id          VARCHAR(64)  NOT NULL,
  external_proj       VARCHAR(255),
  external_proj_label VARCHAR(200),
  next_number         INTEGER      NOT NULL,
  updated_at          TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, project_id)
);

CREATE TABLE requirement_source_config (
  company_id   VARCHAR(64) NOT NULL PRIMARY KEY,
  source_key   VARCHAR(32) NOT NULL,
  connector_id VARCHAR(64),
  mapping_json TEXT,
  state        VARCHAR(16) NOT NULL,
  confirmed_by VARCHAR(64),
  confirmed_at TIMESTAMPTZ(3),
  updated_at   TIMESTAMPTZ(3) NOT NULL
);

-- PgRequirementTrailStore: which tasks were done for a requirement, its tags and its progress record.
CREATE TABLE requirement_task (
  company_id VARCHAR(64)  NOT NULL,
  task_id    VARCHAR(64)  NOT NULL,
  scope_id   VARCHAR(64)  NOT NULL,
  req_ref    VARCHAR(255) NOT NULL,
  created_at TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, task_id, scope_id, req_ref)
);
CREATE INDEX idx_reqtask_req ON requirement_task (company_id, scope_id, req_ref);

CREATE TABLE requirement_tag (
  company_id VARCHAR(64)  NOT NULL,
  scope_id   VARCHAR(64)  NOT NULL,
  req_ref    VARCHAR(255) NOT NULL,
  tag        VARCHAR(32)  NOT NULL,
  by_person  BOOLEAN      NOT NULL,
  position   INTEGER      NOT NULL,
  created_at TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, scope_id, req_ref, tag)
);

CREATE TABLE requirement_event (
  company_id VARCHAR(64)  NOT NULL,
  id         VARCHAR(64)  NOT NULL,
  scope_id   VARCHAR(64)  NOT NULL,
  req_ref    VARCHAR(255) NOT NULL,
  action     VARCHAR(32)  NOT NULL,
  detail     TEXT,
  reason     TEXT,
  task_id    VARCHAR(64),
  actor      VARCHAR(255),
  at         TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_reqevent_req ON requirement_event (company_id, scope_id, req_ref, at);

-- PgWorkFileStore: work files, and which chat reply produced which file.
CREATE TABLE work_file (
  company_id VARCHAR(64)   NOT NULL,
  id         VARCHAR(64)   NOT NULL,
  name       VARCHAR(255)  NOT NULL,
  kind       VARCHAR(16)   NOT NULL,
  mime_type  VARCHAR(128)  NOT NULL,
  size       BIGINT        NOT NULL,
  storage    VARCHAR(32)   NOT NULL,
  location   VARCHAR(1024) NOT NULL,
  owner      VARCHAR(128)  NOT NULL,
  agent_id   VARCHAR(64)   NOT NULL,
  task_id    VARCHAR(64)   NOT NULL,
  origin     VARCHAR(16)   NOT NULL,
  deleted    BOOLEAN       NOT NULL,
  created_at TIMESTAMPTZ(3) NOT NULL,
  updated_at TIMESTAMPTZ(3) NOT NULL,
  tags       VARCHAR(512)  NOT NULL DEFAULT '',
  tag_state  VARCHAR(8)    NOT NULL DEFAULT '',
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_work_file_owner ON work_file (company_id, owner, deleted, updated_at);
CREATE INDEX idx_work_file_agent ON work_file (company_id, agent_id, deleted, updated_at);
CREATE INDEX idx_work_file_task ON work_file (company_id, task_id);

CREATE TABLE work_file_ref (
  company_id VARCHAR(64) NOT NULL,
  file_id    VARCHAR(64) NOT NULL,
  session_id VARCHAR(64) NOT NULL,
  message_id VARCHAR(64) NOT NULL,
  created_at TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, file_id, message_id)
);

-- PgFileFolderStore: folders and where owned files are placed in them.
CREATE TABLE file_folder (
  company_id VARCHAR(64)  NOT NULL,
  id         VARCHAR(64)  NOT NULL,
  owner      VARCHAR(190) NOT NULL,
  name       VARCHAR(255) NOT NULL,
  parent_id  VARCHAR(64)  NOT NULL DEFAULT '',
  deleted    BOOLEAN      NOT NULL DEFAULT FALSE,
  created_at TIMESTAMPTZ(3) NOT NULL,
  updated_at TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_file_folder_owner ON file_folder (company_id, owner, deleted);

CREATE TABLE file_placement (
  company_id VARCHAR(64)  NOT NULL,
  owner      VARCHAR(190) NOT NULL,
  file_id    VARCHAR(64)  NOT NULL,
  folder_id  VARCHAR(64)  NOT NULL DEFAULT '',
  placed_by  VARCHAR(16)  NOT NULL,
  updated_at TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, owner, file_id)
);

-- JdbcFileUploadStore: unfinished uploads, so a broken connection can be resumed.
CREATE TABLE file_upload (
  company_id VARCHAR(64)  NOT NULL,
  id         VARCHAR(64)  NOT NULL,
  owner      VARCHAR(128) NOT NULL,
  size       BIGINT       NOT NULL,
  received   BIGINT       NOT NULL,
  parts      INTEGER      NOT NULL,
  storage    VARCHAR(64)  NOT NULL,
  created_at TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_file_upload_created ON file_upload (company_id, created_at);

-- PgSkillStore: skills and the list of skills each owner has toggled on.
CREATE TABLE skill (
  company_id  VARCHAR(64)  NOT NULL,
  id          VARCHAR(64)  NOT NULL,
  name        VARCHAR(255) NOT NULL,
  description VARCHAR(1024),
  category    VARCHAR(64),
  content     TEXT,
  space       VARCHAR(512),
  enabled     BOOLEAN      NOT NULL,
  deleted     BOOLEAN      NOT NULL,
  created_by  VARCHAR(128),
  updated_by  VARCHAR(128),
  created_at  TIMESTAMPTZ(3) NOT NULL,
  updated_at  TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id)
);

CREATE TABLE skill_binding (
  company_id VARCHAR(64) NOT NULL,
  owner_type VARCHAR(16) NOT NULL,
  owner_id   VARCHAR(64) NOT NULL,
  skill_ids  TEXT        NOT NULL,
  updated_at TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, owner_type, owner_id)
);

-- PgSkillDeletionStore: a skill an agent asked to have removed, pending its owner's decision.
CREATE TABLE skill_deletion (
  company_id VARCHAR(64)   NOT NULL,
  id         VARCHAR(64)   NOT NULL,
  skill_id   VARCHAR(64)   NOT NULL,
  skill_name VARCHAR(255),
  agent_id   VARCHAR(64),
  requester  VARCHAR(190)  NOT NULL,
  session_id VARCHAR(64),
  message_id VARCHAR(64),
  status     VARCHAR(16)   NOT NULL,
  created_at TIMESTAMPTZ(3) NOT NULL,
  updated_at TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_skill_deletion_agent ON skill_deletion (company_id, agent_id, created_at);

-- PgChannelBindAttemptStore: wrong "绑定 code" guesses, so a restart doesn't hand a guesser a fresh allowance.
CREATE TABLE channel_bind_attempt (
  company_id  VARCHAR(64)  NOT NULL,
  channel     VARCHAR(32)  NOT NULL,
  external_id VARCHAR(128) NOT NULL,
  failures    INTEGER      NOT NULL,
  updated_at  TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, channel, external_id)
);

-- PgChannelLeaseStore: which instance is serving a channel (one row per company and channel).
CREATE TABLE channel_lease (
  company_id VARCHAR(64) NOT NULL,
  channel    VARCHAR(32) NOT NULL,
  instance   VARCHAR(64) NOT NULL,
  expires_at TIMESTAMPTZ(3) NOT NULL,
  updated_at TIMESTAMPTZ(3) NOT NULL,
  version    BIGINT      NOT NULL DEFAULT 1,
  PRIMARY KEY (company_id, channel)
);

-- PgEmployeeChannelIdentityStore: one encrypted token per employee and channel.
CREATE TABLE channel_employee_identity (
  company_id   VARCHAR(64)   NOT NULL,
  owner        VARCHAR(128)  NOT NULL,
  channel      VARCHAR(32)   NOT NULL,
  external_id  VARCHAR(128),
  token_cipher VARCHAR(2048) NOT NULL,
  enabled      BOOLEAN       NOT NULL,
  created_at   TIMESTAMPTZ(3) NOT NULL,
  updated_at   TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, owner, channel)
);

-- PgEventLinkStore: what a cluster is made of.
CREATE TABLE event_link (
  company_id VARCHAR(64)  NOT NULL,
  cluster_id VARCHAR(64)  NOT NULL,
  link_type  VARCHAR(32)  NOT NULL,
  target     VARCHAR(128) NOT NULL,
  created_at TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, cluster_id, link_type, target)
);

-- PgChannelAttachmentStore: what each channel message carried and which Files entry holds it.
CREATE TABLE channel_attachment (
  company_id   VARCHAR(64)  NOT NULL,
  id           VARCHAR(64)  NOT NULL,
  owner        VARCHAR(128) NOT NULL,
  channel      VARCHAR(32)  NOT NULL,
  message_id   VARCHAR(255) NOT NULL,
  external_key VARCHAR(255) NOT NULL,
  name         VARCHAR(255),
  mime_type    VARCHAR(128),
  size_bytes   BIGINT       NOT NULL,
  file_id      VARCHAR(64),
  sha256       VARCHAR(64),
  status       VARCHAR(16)  NOT NULL,
  error        VARCHAR(1000),
  created_at   TIMESTAMPTZ(3) NOT NULL,
  transcript   TEXT,
  PRIMARY KEY (company_id, id),
  CONSTRAINT uk_attachment_message UNIQUE (company_id, channel, message_id, external_key)
);
CREATE INDEX idx_attachment_hash ON channel_attachment (company_id, sha256);

-- PgChannelChatBindingStore: one row per chat, naming the project it belongs to.
CREATE TABLE channel_chat (
  company_id       VARCHAR(64)  NOT NULL,
  channel          VARCHAR(32)  NOT NULL,
  external_chat_id VARCHAR(128) NOT NULL,
  project_id       VARCHAR(64)  NOT NULL,
  bound_by         VARCHAR(128) NOT NULL,
  created_at       TIMESTAMPTZ(3) NOT NULL,
  updated_at       TIMESTAMPTZ(3) NOT NULL,
  robot_webhook    VARCHAR(1024),
  PRIMARY KEY (company_id, channel, external_chat_id)
);
CREATE INDEX idx_chat_project ON channel_chat (company_id, project_id);

-- PgChannelOutboxStore: the outgoing queue, claimed row by row.
CREATE TABLE channel_outbox (
  company_id      VARCHAR(64)  NOT NULL,
  id              VARCHAR(64)  NOT NULL,
  owner           VARCHAR(128) NOT NULL,
  channel         VARCHAR(32)  NOT NULL,
  body            TEXT         NOT NULL,
  origin          VARCHAR(16)  NOT NULL,
  approved        BOOLEAN      NOT NULL,
  idempotency_key VARCHAR(128),
  status          VARCHAR(16)  NOT NULL,
  attempts        INTEGER      NOT NULL,
  next_at         TIMESTAMPTZ(3) NOT NULL,
  external_id     VARCHAR(255),
  error           VARCHAR(1000),
  created_at      TIMESTAMPTZ(3) NOT NULL,
  updated_at      TIMESTAMPTZ(3) NOT NULL,
  format          VARCHAR(16)  NOT NULL DEFAULT 'text',
  sender_identity VARCHAR(16)  NOT NULL DEFAULT 'bot',
  attachments     TEXT,
  destination     VARCHAR(128),
  PRIMARY KEY (company_id, id),
  CONSTRAINT uk_outbox_idem UNIQUE (company_id, idempotency_key)
);
CREATE INDEX idx_outbox_due ON channel_outbox (company_id, status, next_at);

-- PgEventClusterStore: one row per thing being worked on, unique by its cluster key within the company.
CREATE TABLE event_cluster (
  company_id       VARCHAR(64)  NOT NULL,
  id               VARCHAR(64)  NOT NULL,
  cluster_key      VARCHAR(512) NOT NULL,
  scope            VARCHAR(16)  NOT NULL,
  owner            VARCHAR(128) NOT NULL,
  project_id       VARCHAR(64),
  title            VARCHAR(512),
  summary          TEXT,
  state            VARCHAR(24)  NOT NULL,
  last_message_id  VARCHAR(64),
  last_activity_at TIMESTAMPTZ(3) NOT NULL,
  created_at       TIMESTAMPTZ(3) NOT NULL,
  updated_at       TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id),
  CONSTRAINT uk_cluster_key UNIQUE (company_id, cluster_key)
);
CREATE INDEX idx_cluster_owner ON event_cluster (company_id, owner, last_activity_at);
CREATE INDEX idx_cluster_project ON event_cluster (company_id, project_id, last_activity_at);

-- PgEventDecisionStore: the append-only judgement log.
CREATE TABLE event_decision (
  company_id VARCHAR(64)  NOT NULL,
  id         VARCHAR(64)  NOT NULL,
  cluster_id VARCHAR(64)  NOT NULL,
  stage      VARCHAR(32)  NOT NULL,
  action     VARCHAR(32)  NOT NULL,
  confidence DOUBLE PRECISION NOT NULL,
  reason     VARCHAR(1000),
  decided_by VARCHAR(16)  NOT NULL,
  created_at TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_decision_cluster ON event_decision (company_id, cluster_id, created_at);

-- PgNotificationLogStore: one row per notification attempt, updated in place.
CREATE TABLE notification_log (
  company_id VARCHAR(64)  NOT NULL,
  id         VARCHAR(64)  NOT NULL,
  owner      VARCHAR(128) NOT NULL,
  channel    VARCHAR(32)  NOT NULL,
  body       TEXT         NOT NULL,
  status     VARCHAR(16)  NOT NULL,
  error      VARCHAR(1000),
  created_at TIMESTAMPTZ(3) NOT NULL,
  sent_at    TIMESTAMPTZ(3),
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_notification_owner ON notification_log (company_id, owner, created_at);

-- PgNotifyStore: notifications, deliveries, channels, routes, silences and detectors.
CREATE TABLE notification (
  company_id  VARCHAR(64)  NOT NULL,
  id          VARCHAR(64)  NOT NULL,
  kind        VARCHAR(16)  NOT NULL,
  source      VARCHAR(64)  NOT NULL,
  severity    VARCHAR(16)  NOT NULL,
  title       VARCHAR(500) NOT NULL,
  body        TEXT,
  link        VARCHAR(1000),
  labels      TEXT,
  fingerprint VARCHAR(190),
  status      VARCHAR(16)  NOT NULL,
  recipient   VARCHAR(128),
  inapp       BOOLEAN      NOT NULL DEFAULT TRUE,
  alert_count INTEGER      NOT NULL DEFAULT 1,
  first_at    TIMESTAMPTZ(3) NOT NULL,
  last_at     TIMESTAMPTZ(3) NOT NULL,
  resolved_at TIMESTAMPTZ(3),
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_notification_fp ON notification (company_id, fingerprint, status);
CREATE INDEX idx_notification_list ON notification (company_id, status, last_at);

CREATE TABLE notification_delivery (
  company_id      VARCHAR(64)  NOT NULL,
  id              VARCHAR(64)  NOT NULL,
  notification_id VARCHAR(64)  NOT NULL,
  channel_id      VARCHAR(64)  NOT NULL,
  target          VARCHAR(255) NOT NULL DEFAULT '',
  state           VARCHAR(16)  NOT NULL,
  attempts        INTEGER      NOT NULL DEFAULT 0,
  next_at         TIMESTAMPTZ(3) NOT NULL,
  error           TEXT,
  sent_at         TIMESTAMPTZ(3),
  ack_at          TIMESTAMPTZ(3),
  created_at      TIMESTAMPTZ(3) NOT NULL,
  lease_until     TIMESTAMPTZ(3),
  group_key       VARCHAR(190),
  PRIMARY KEY (company_id, id),
  CONSTRAINT uk_delivery UNIQUE (company_id, notification_id, channel_id, target)
);
CREATE INDEX idx_delivery_due ON notification_delivery (company_id, state, next_at);

CREATE TABLE notification_channel (
  company_id           VARCHAR(64)  NOT NULL,
  id                   VARCHAR(64)  NOT NULL,
  type                 VARCHAR(16)  NOT NULL,
  name                 VARCHAR(200) NOT NULL,
  target               VARCHAR(1000),
  enabled              BOOLEAN      NOT NULL DEFAULT TRUE,
  config_cipher        TEXT,
  min_severity         VARCHAR(16)  NOT NULL DEFAULT 'INFO',
  consecutive_failures INTEGER      NOT NULL DEFAULT 0,
  last_success_at      TIMESTAMPTZ(3),
  last_error           TEXT,
  created_at           TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id)
);

CREATE TABLE notification_route (
  company_id     VARCHAR(64)  NOT NULL,
  id             VARCHAR(64)  NOT NULL,
  name           VARCHAR(200) NOT NULL,
  match_kind     VARCHAR(16),
  match_source   VARCHAR(64),
  min_severity   VARCHAR(16)  NOT NULL DEFAULT 'INFO',
  labels         TEXT,
  enabled        BOOLEAN      NOT NULL DEFAULT TRUE,
  channel_ids    TEXT,
  repeat_minutes INTEGER      NOT NULL DEFAULT 0,
  group_minutes  INTEGER      NOT NULL DEFAULT 0,
  created_at     TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id)
);

CREATE TABLE notification_silence (
  company_id VARCHAR(64)  NOT NULL,
  id         VARCHAR(64)  NOT NULL,
  source     VARCHAR(64),
  labels     TEXT,
  starts_at  TIMESTAMPTZ(3) NOT NULL,
  ends_at    TIMESTAMPTZ(3) NOT NULL,
  reason     VARCHAR(500),
  created_by VARCHAR(128),
  created_at TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id)
);

CREATE TABLE notification_detector (
  company_id       VARCHAR(64) NOT NULL,
  detector_key     VARCHAR(64) NOT NULL,
  enabled          BOOLEAN     NOT NULL DEFAULT TRUE,
  threshold_json   TEXT,
  interval_seconds INTEGER     NOT NULL DEFAULT 60,
  last_run_at      TIMESTAMPTZ(3),
  last_reading     VARCHAR(500),
  PRIMARY KEY (company_id, detector_key)
);

-- PgNoticeStore: to-do items.
CREATE TABLE notice (
  company_id VARCHAR(64)  NOT NULL,
  id         VARCHAR(64)  NOT NULL,
  owner      VARCHAR(128) NOT NULL,
  notice_key VARCHAR(200) NOT NULL,
  kind       VARCHAR(16)  NOT NULL,
  state      VARCHAR(16)  NOT NULL,
  title      VARCHAR(500) NOT NULL,
  body       TEXT,
  actor      VARCHAR(255),
  link_type  VARCHAR(32),
  link_id    VARCHAR(128),
  created_at TIMESTAMPTZ(3) NOT NULL,
  updated_at TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id),
  CONSTRAINT uk_notice_key UNIQUE (company_id, owner, notice_key)
);
CREATE INDEX idx_notice_owner ON notice (company_id, owner, updated_at);

-- PgInboxStore: received events, extracted to-dos and per-user source settings.
CREATE TABLE inbox_event (
  company_id    VARCHAR(64)  NOT NULL,
  id            VARCHAR(64)  NOT NULL,
  owner         VARCHAR(128) NOT NULL,
  source        VARCHAR(32)  NOT NULL,
  external_id   VARCHAR(255) NOT NULL,
  chat_id       VARCHAR(128),
  chat_name     VARCHAR(255),
  chat_type     VARCHAR(16),
  thread_id     VARCHAR(128),
  sender_id     VARCHAR(128),
  sender_name   VARCHAR(255),
  text          TEXT,
  mentions_me   BOOLEAN      NOT NULL,
  raw           TEXT,
  priority      VARCHAR(16)  NOT NULL,
  triage_reason VARCHAR(255),
  processed     BOOLEAN      NOT NULL,
  handling      VARCHAR(16),
  occurred_at   TIMESTAMPTZ(3),
  received_at   TIMESTAMPTZ(3) NOT NULL,
  updated_at    TIMESTAMPTZ(3) NOT NULL,
  msg_kind      VARCHAR(32),
  event_id      VARCHAR(128),
  sender_type   VARCHAR(16),
  mentions      TEXT,
  reply_to      VARCHAR(128),
  revised_at    TIMESTAMPTZ(3),
  recalled_at   TIMESTAMPTZ(3),
  project_id    VARCHAR(64),
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_inbox_pending ON inbox_event (company_id, owner, priority, processed, received_at);
CREATE INDEX idx_inbox_project ON inbox_event (company_id, project_id, received_at);
CREATE INDEX idx_inbox_received ON inbox_event (company_id, received_at);

CREATE TABLE inbox_todo (
  company_id  VARCHAR(64)  NOT NULL,
  id          VARCHAR(64)  NOT NULL,
  owner       VARCHAR(128) NOT NULL,
  title       VARCHAR(500) NOT NULL,
  detail      TEXT,
  requester   VARCHAR(255),
  due         VARCHAR(128),
  event_ids   TEXT,
  source      VARCHAR(255),
  status      VARCHAR(16)  NOT NULL,
  task_id     VARCHAR(64),
  created_at  TIMESTAMPTZ(3) NOT NULL,
  updated_at  TIMESTAMPTZ(3) NOT NULL,
  requirement VARCHAR(255),
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_todo_owner ON inbox_todo (company_id, owner, created_at);

CREATE TABLE event_source (
  company_id         VARCHAR(64)  NOT NULL,
  owner              VARCHAR(128) NOT NULL,
  type               VARCHAR(32)  NOT NULL,
  app_id             VARCHAR(128),
  secret_cipher      VARCHAR(1024),
  enabled            BOOLEAN      NOT NULL,
  owner_external_id  VARCHAR(128),
  bind_code          VARCHAR(32),
  vip_names          TEXT,
  urgent_keywords    TEXT,
  digest_time        VARCHAR(8),
  timezone           VARCHAR(64),
  secretary_agent_id VARCHAR(64),
  last_digest_date   VARCHAR(16),
  last_hourly_at     TIMESTAMPTZ(3),
  status             VARCHAR(32),
  last_error         VARCHAR(1024),
  created_at         TIMESTAMPTZ(3) NOT NULL,
  updated_at         TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, owner, type)
);

-- PgObservabilityStore: traces, spans, model calls, quality signals and their rollups.
CREATE TABLE obs_trace (
  company_id  VARCHAR(64)  NOT NULL,
  id          VARCHAR(128) NOT NULL,
  kind        VARCHAR(16)  NOT NULL,
  subject_id  VARCHAR(64),
  user_id     VARCHAR(64),
  agent_id    VARCHAR(64),
  project_id  VARCHAR(64),
  started_at  TIMESTAMPTZ(3) NOT NULL,
  ended_at    TIMESTAMPTZ(3),
  status      VARCHAR(16)  NOT NULL,
  summary     TEXT,
  flow        VARCHAR(40),
  model       VARCHAR(100),
  duration_ms BIGINT,
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_obs_trace_subject ON obs_trace (company_id, subject_id, started_at);
CREATE INDEX idx_obs_trace_time ON obs_trace (company_id, started_at);

CREATE TABLE obs_span (
  company_id         VARCHAR(64)  NOT NULL,
  id                 VARCHAR(64)  NOT NULL,
  trace_id           VARCHAR(128) NOT NULL,
  parent_span_id     VARCHAR(64),
  kind               VARCHAR(24)  NOT NULL,
  name               VARCHAR(160) NOT NULL,
  step               VARCHAR(64),
  attempt            INTEGER      NOT NULL DEFAULT 1,
  started_at         TIMESTAMPTZ(3) NOT NULL,
  ended_at           TIMESTAMPTZ(3),
  status             VARCHAR(16)  NOT NULL,
  error_code         VARCHAR(64),
  model              VARCHAR(100),
  provider           VARCHAR(40),
  tokens_in          BIGINT,
  tokens_out         BIGINT,
  tokens_cache_read  BIGINT,
  tokens_cache_write BIGINT,
  cost_usd           NUMERIC(12,6),
  attributes         TEXT,
  sample_rate        DOUBLE PRECISION NOT NULL DEFAULT 1,
  duration_ms        BIGINT,
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_obs_span_trace ON obs_span (company_id, trace_id, started_at);
CREATE INDEX idx_obs_span_kind ON obs_span (company_id, kind, started_at);

CREATE TABLE obs_model_call (
  company_id         VARCHAR(64)  NOT NULL,
  id                 VARCHAR(64)  NOT NULL,
  trace_id           VARCHAR(128) NOT NULL,
  span_id            VARCHAR(64),
  model              VARCHAR(100) NOT NULL,
  provider           VARCHAR(40)  NOT NULL,
  price_snapshot     TEXT,
  tokens_in          BIGINT       NOT NULL DEFAULT 0,
  tokens_out         BIGINT       NOT NULL DEFAULT 0,
  tokens_cache_read  BIGINT       NOT NULL DEFAULT 0,
  tokens_cache_write BIGINT       NOT NULL DEFAULT 0,
  cost_usd           NUMERIC(12,6) NOT NULL DEFAULT 0,
  ttft_ms            INTEGER,
  total_ms           INTEGER,
  status             VARCHAR(16)  NOT NULL,
  error_code         VARCHAR(64),
  created_at         TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_obs_call_trace ON obs_model_call (company_id, trace_id);
CREATE INDEX idx_obs_call_model ON obs_model_call (company_id, model, created_at);
CREATE INDEX idx_obs_call_time ON obs_model_call (company_id, created_at);

CREATE TABLE obs_slo (
  company_id          VARCHAR(64) NOT NULL PRIMARY KEY,
  name                VARCHAR(100) NOT NULL,
  window_days         INTEGER NOT NULL DEFAULT 7,
  target_success_rate DOUBLE PRECISION NOT NULL DEFAULT 0.95,
  p95_budget_ms       BIGINT NOT NULL DEFAULT 30000,
  enabled             BOOLEAN NOT NULL DEFAULT TRUE,
  updated_at          TIMESTAMPTZ(3) NOT NULL
);

CREATE TABLE obs_cost_rollup (
  company_id   VARCHAR(64)   NOT NULL,
  bucket_start TIMESTAMPTZ(3) NOT NULL,
  bucket       VARCHAR(8)    NOT NULL,
  rollup_key   VARCHAR(100)  NOT NULL,
  calls        INTEGER       NOT NULL DEFAULT 0,
  cost_usd     NUMERIC(12,6) NOT NULL DEFAULT 0,
  tokens_in    BIGINT        NOT NULL DEFAULT 0,
  tokens_out   BIGINT        NOT NULL DEFAULT 0,
  PRIMARY KEY (company_id, bucket, bucket_start, rollup_key)
);

CREATE TABLE obs_latency_rollup (
  company_id   VARCHAR(64) NOT NULL,
  bucket_start TIMESTAMPTZ(3) NOT NULL,
  bucket       VARCHAR(8)  NOT NULL,
  segment      VARCHAR(32) NOT NULL,
  count        INTEGER     NOT NULL DEFAULT 0,
  p50_ms       BIGINT      NOT NULL DEFAULT 0,
  p95_ms       BIGINT      NOT NULL DEFAULT 0,
  p99_ms       BIGINT      NOT NULL DEFAULT 0,
  PRIMARY KEY (company_id, bucket, bucket_start, segment)
);

CREATE TABLE obs_quality_rollup (
  company_id   VARCHAR(64) NOT NULL,
  bucket_start TIMESTAMPTZ(3) NOT NULL,
  bucket       VARCHAR(8)  NOT NULL,
  flow         VARCHAR(40) NOT NULL DEFAULT '',
  model        VARCHAR(100) NOT NULL DEFAULT '',
  signal_type  VARCHAR(32) NOT NULL,
  count        INTEGER     NOT NULL DEFAULT 0,
  sum_value    DOUBLE PRECISION NOT NULL DEFAULT 0,
  PRIMARY KEY (company_id, bucket, bucket_start, flow, model, signal_type)
);

CREATE TABLE obs_quality_signal (
  company_id   VARCHAR(64)  NOT NULL,
  id           VARCHAR(64)  NOT NULL,
  trace_id     VARCHAR(128) NOT NULL,
  task_id      VARCHAR(64),
  type         VARCHAR(32)  NOT NULL,
  signal_value DOUBLE PRECISION NOT NULL DEFAULT 0,
  source       VARCHAR(32)  NOT NULL,
  confidence   DOUBLE PRECISION,
  created_at   TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_obs_quality_trace ON obs_quality_signal (company_id, trace_id);
CREATE INDEX idx_obs_quality_type ON obs_quality_signal (company_id, type, created_at);

-- PgAdvancementStore: where each work item stands, and an append-only log.
CREATE TABLE advancement_item (
  company_id  VARCHAR(64)  NOT NULL,
  item_type   VARCHAR(32)  NOT NULL,
  ref_id      VARCHAR(64)  NOT NULL,
  owner       VARCHAR(255) NOT NULL,
  project_id  VARCHAR(64),
  wait_kind   VARCHAR(32),
  question_id VARCHAR(128),
  state       VARCHAR(16)  NOT NULL,
  auto_steps  INTEGER      NOT NULL,
  retried     BOOLEAN      NOT NULL,
  last_action VARCHAR(32),
  last_reason TEXT,
  remind_at   TIMESTAMPTZ(3),
  reminded    BOOLEAN      NOT NULL,
  lease_until TIMESTAMPTZ(3),
  created_at  TIMESTAMPTZ(3) NOT NULL,
  updated_at  TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, item_type, ref_id)
);

CREATE TABLE advancement_run (
  company_id VARCHAR(64)  NOT NULL,
  id         VARCHAR(64)  NOT NULL,
  item_type  VARCHAR(32)  NOT NULL,
  ref_id     VARCHAR(64)  NOT NULL,
  owner      VARCHAR(255) NOT NULL,
  wait_kind  VARCHAR(32),
  action     VARCHAR(32)  NOT NULL,
  reason     TEXT,
  detail     TEXT,
  at_time    TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_advancement_run_owner ON advancement_run (company_id, owner, at_time);
CREATE INDEX idx_advancement_run_ref ON advancement_run (company_id, item_type, ref_id, at_time);

-- PgProxyConfirmStore: rules and the records of what was confirmed.
CREATE TABLE proxy_confirm_rule (
  company_id VARCHAR(64)  NOT NULL,
  owner      VARCHAR(255) NOT NULL,
  project_id VARCHAR(64)  NOT NULL,
  enabled    BOOLEAN      NOT NULL,
  types      VARCHAR(512) NOT NULL,
  updated_at TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, owner, project_id)
);

CREATE TABLE proxy_confirm_record (
  company_id  VARCHAR(64)  NOT NULL,
  id          VARCHAR(64)  NOT NULL,
  owner       VARCHAR(255) NOT NULL,
  project_id  VARCHAR(64)  NOT NULL,
  type        VARCHAR(32)  NOT NULL,
  object_type VARCHAR(32)  NOT NULL,
  object_id   VARCHAR(64)  NOT NULL,
  reason      TEXT         NOT NULL,
  revocable   BOOLEAN      NOT NULL,
  status      VARCHAR(16)  NOT NULL,
  at_time     TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_proxy_confirm_owner ON proxy_confirm_record (company_id, owner, at_time);

-- PgObsExperimentStore: experiment config (one per company) and the task-to-variant assignments.
CREATE TABLE obs_experiment_config (
  company_id     VARCHAR(64)  NOT NULL PRIMARY KEY,
  experiment_key VARCHAR(100) NOT NULL,
  enabled        BOOLEAN      NOT NULL DEFAULT FALSE,
  model_a        VARCHAR(100) NOT NULL,
  model_b        VARCHAR(100) NOT NULL,
  share_b        DOUBLE PRECISION NOT NULL DEFAULT 0.5,
  updated_at     TIMESTAMPTZ(3) NOT NULL
);

CREATE TABLE obs_experiment_assignment (
  company_id     VARCHAR(64)  NOT NULL,
  task_id        VARCHAR(64)  NOT NULL,
  experiment_key VARCHAR(100) NOT NULL,
  variant        VARCHAR(16)  NOT NULL,
  model          VARCHAR(100) NOT NULL,
  created_at     TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, task_id)
);

-- JdbcEmployeeDropStore: one row per departed employee, the latest time they left.
CREATE TABLE employee_drop (
  company_id VARCHAR(64)  NOT NULL,
  user_id    VARCHAR(128) NOT NULL,
  left_at    TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, user_id)
);
CREATE INDEX idx_employee_drop_left ON employee_drop (company_id, left_at);

-- JdbcWorkerBindingStore: one-time codes that bind a Worker to a person (found by hash, without a company).
CREATE TABLE worker_binding_code (
  code_hash  VARCHAR(64)  NOT NULL PRIMARY KEY,
  company_id VARCHAR(64)  NOT NULL,
  user_id    VARCHAR(128) NOT NULL,
  expires_at TIMESTAMPTZ(3) NOT NULL
);

-- JdbcWorkerPreferenceStore: each employee's preferred Worker per run type.
CREATE TABLE worker_preference (
  company_id  VARCHAR(64)  NOT NULL,
  user_id     VARCHAR(128) NOT NULL,
  run_on      VARCHAR(16)  NOT NULL,
  worker_id   VARCHAR(64)  NOT NULL,
  last_run_at TIMESTAMPTZ(3),
  PRIMARY KEY (company_id, user_id, run_on)
);

-- PgApiKeyStore: the company's shared API key pool.
CREATE TABLE api_key (
  company_id       VARCHAR(64)   NOT NULL,
  id               VARCHAR(64)   NOT NULL,
  name             VARCHAR(255)  NOT NULL,
  openai_base      VARCHAR(1024),
  anthropic_base   VARCHAR(1024),
  key_cipher       VARCHAR(4096) NOT NULL,
  anthropic_bearer BOOLEAN       NOT NULL DEFAULT FALSE,
  enabled          BOOLEAN       NOT NULL DEFAULT TRUE,
  priority         INTEGER       NOT NULL DEFAULT 1,
  status           VARCHAR(16)   NOT NULL DEFAULT 'unknown',
  last_error       VARCHAR(1000),
  checked_at       TIMESTAMPTZ(3),
  created_at       TIMESTAMPTZ(3) NOT NULL,
  updated_at       TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_api_key_priority ON api_key (company_id, priority);

-- PgGlossaryStore: the company's own terms and each project's.
CREATE TABLE glossary_term (
  company_id VARCHAR(64)  NOT NULL,
  id         VARCHAR(64)  NOT NULL,
  project_id VARCHAR(64),
  term       VARCHAR(255) NOT NULL,
  aliases    TEXT,
  category   VARCHAR(32),
  source     VARCHAR(32)  NOT NULL,
  source_ref VARCHAR(512),
  created_by VARCHAR(128),
  created_at TIMESTAMPTZ(3) NOT NULL,
  updated_at TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_glossary_project ON glossary_term (company_id, project_id);

-- PgHandoverRecordStore: handover audit rows.
CREATE TABLE handover_record (
  company_id    VARCHAR(64)  NOT NULL,
  id            VARCHAR(64)  NOT NULL,
  from_user_id  VARCHAR(64)  NOT NULL,
  from_username VARCHAR(128) NOT NULL,
  to_user_id    VARCHAR(64)  NOT NULL,
  to_username   VARCHAR(128) NOT NULL,
  by_user_id    VARCHAR(64)  NOT NULL,
  status        VARCHAR(16)  NOT NULL,
  summary_json  TEXT,
  created_at    TIMESTAMPTZ(3) NOT NULL,
  finished_at   TIMESTAMPTZ(3),
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_handover_created ON handover_record (company_id, created_at);

-- PgKnowledgeBaseStore: knowledge bases, per-person authorisations and the search-scope narrowing.
CREATE TABLE knowledge_base (
  company_id VARCHAR(64)  NOT NULL,
  id         VARCHAR(64)  NOT NULL,
  name       VARCHAR(128) NOT NULL,
  kind       VARCHAR(16)  NOT NULL,
  endpoint   VARCHAR(1024),
  config     TEXT,
  enabled    BOOLEAN      NOT NULL DEFAULT TRUE,
  auth_mode  VARCHAR(16)  NOT NULL DEFAULT 'NONE',
  health     VARCHAR(16)  NOT NULL DEFAULT 'unknown',
  last_error VARCHAR(1024),
  last_ok_at TIMESTAMPTZ(3),
  created_at TIMESTAMPTZ(3) NOT NULL,
  updated_at TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id)
);

CREATE TABLE knowledge_base_auth (
  company_id     VARCHAR(64)  NOT NULL,
  base_id        VARCHAR(64)  NOT NULL,
  owner          VARCHAR(255) NOT NULL,
  status         VARCHAR(16)  NOT NULL,
  credential_ref TEXT,
  refresh_ref    TEXT,
  authorized_at  TIMESTAMPTZ(3),
  expires_at     TIMESTAMPTZ(3),
  PRIMARY KEY (company_id, base_id, owner)
);

CREATE TABLE knowledge_selection (
  company_id VARCHAR(64)   NOT NULL,
  scope_type VARCHAR(16)   NOT NULL,
  scope_id   VARCHAR(64)   NOT NULL,
  base_ids   VARCHAR(1024) NOT NULL,
  updated_at TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, scope_type, scope_id)
);

-- PgKnowledgeChunkStore: the built-in knowledge index; the 2-gram GIN indexes are made by the store when pg_bigm exists.
CREATE TABLE knowledge_chunk (
  company_id        VARCHAR(64)  NOT NULL,
  id                VARCHAR(64)  NOT NULL,
  base_id           VARCHAR(64)  NOT NULL,
  source_type       VARCHAR(32)  NOT NULL,
  source_id         VARCHAR(64)  NOT NULL,
  seq               INTEGER      NOT NULL,
  title             VARCHAR(255),
  locator           VARCHAR(255),
  text              TEXT         NOT NULL,
  owner             VARCHAR(255),
  agent_id          VARCHAR(64),
  project_id        VARCHAR(64),
  source_updated_at TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_knowledge_source ON knowledge_chunk (company_id, base_id, source_type, source_id);
CREATE INDEX idx_knowledge_scope ON knowledge_chunk (company_id, owner, agent_id, project_id);

-- JdbcUsageStore: one row per model call (analytics data; ClickHouse may hold it instead).
CREATE TABLE token_usage (
  company_id     VARCHAR(64)  NOT NULL,
  id             VARCHAR(64)  NOT NULL,
  at             TIMESTAMPTZ(3) NOT NULL,
  user_name      VARCHAR(128),
  source         VARCHAR(32)  NOT NULL,
  agent_id       VARCHAR(64),
  task_id        VARCHAR(64),
  session_id     VARCHAR(64),
  run_id         VARCHAR(64),
  cli            VARCHAR(32),
  model          VARCHAR(128),
  input_tokens   BIGINT NOT NULL,
  cache_read     BIGINT NOT NULL,
  cache_write    BIGINT NOT NULL,
  cache_write_1h BIGINT NOT NULL,
  output_tokens  BIGINT NOT NULL,
  reasoning      BIGINT NOT NULL,
  context_tokens BIGINT,
  cost_usd       DOUBLE PRECISION,
  cli_cost_usd   DOUBLE PRECISION,
  message_id     VARCHAR(64),
  project_id     VARCHAR(64),
  step           VARCHAR(32),
  requests       INTEGER,
  tool_calls     INTEGER,
  duration_ms    BIGINT,
  outcome        VARCHAR(16),
  account        VARCHAR(16),
  credits        DOUBLE PRECISION,
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_usage_task ON token_usage (company_id, task_id);
CREATE INDEX idx_usage_project_at ON token_usage (company_id, project_id, at);
CREATE INDEX idx_usage_user_at ON token_usage (company_id, user_name, at);
CREATE INDEX idx_usage_at ON token_usage (company_id, at);
CREATE INDEX idx_usage_message ON token_usage (company_id, message_id);
CREATE INDEX idx_usage_run ON token_usage (company_id, run_id);

-- PgConnectorStore: connectors the company has connected.
CREATE TABLE connector (
  company_id  VARCHAR(64)   NOT NULL,
  id          VARCHAR(64)   NOT NULL,
  name        VARCHAR(255)  NOT NULL,
  description VARCHAR(1024),
  kind        VARCHAR(16)   NOT NULL,
  auth_method VARCHAR(32)   NOT NULL,
  enabled     BOOLEAN       NOT NULL,
  transport   VARCHAR(16)   NOT NULL,
  endpoint    VARCHAR(2048),
  token_env   VARCHAR(128),
  created_at  TIMESTAMPTZ(3) NOT NULL,
  updated_at  TIMESTAMPTZ(3) NOT NULL,
  category    VARCHAR(16)   NOT NULL DEFAULT 'OTHER',
  is_required BOOLEAN       NOT NULL DEFAULT FALSE,
  PRIMARY KEY (company_id, id)
);

-- PgConnectorCredentialStore: each person's own credential for a connector.
CREATE TABLE connector_credential (
  company_id     VARCHAR(64)   NOT NULL,
  connector_id   VARCHAR(64)   NOT NULL,
  owner          VARCHAR(128)  NOT NULL,
  secret_cipher  VARCHAR(4096) NOT NULL,
  account_label  VARCHAR(255),
  updated_at     TIMESTAMPTZ(3) NOT NULL,
  refresh_cipher VARCHAR(4096),
  expires_at     TIMESTAMPTZ(3),
  PRIMARY KEY (company_id, connector_id, owner)
);

-- PgModelProviderStore: the model CLIs installed for the company.
CREATE TABLE model_provider (
  company_id        VARCHAR(64) NOT NULL,
  id                VARCHAR(64) NOT NULL,
  provider_key      VARCHAR(64) NOT NULL,
  enabled           BOOLEAN     NOT NULL DEFAULT TRUE,
  installed         BOOLEAN     NOT NULL DEFAULT FALSE,
  can_infer         BOOLEAN     NOT NULL DEFAULT FALSE,
  current_version   VARCHAR(64),
  latest_version    VARCHAR(64),
  status            VARCHAR(32) NOT NULL,
  last_checked_at   TIMESTAMPTZ(3),
  models_json       TEXT,
  models_error      VARCHAR(1024),
  models_checked_at TIMESTAMPTZ(3),
  created_at        TIMESTAMPTZ(3) NOT NULL,
  updated_at        TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id),
  CONSTRAINT uq_provider_key UNIQUE (company_id, provider_key)
);

-- PgProviderCredentialStore: the key pool per provider (a delete keeps the row, marked deleted).
CREATE TABLE provider_credential (
  company_id   VARCHAR(64)   NOT NULL,
  id           VARCHAR(64)   NOT NULL,
  provider_key VARCHAR(32)   NOT NULL,
  label        VARCHAR(100)  NOT NULL,
  base_url     VARCHAR(512)  NOT NULL,
  key_cipher   TEXT          NOT NULL,
  bearer       BOOLEAN       NOT NULL,
  priority     INTEGER       NOT NULL,
  enabled      BOOLEAN       NOT NULL,
  status       VARCHAR(16)   NOT NULL,
  last_error   VARCHAR(1000) NOT NULL,
  checked_at   TIMESTAMPTZ(3),
  deleted      BOOLEAN       NOT NULL,
  created_at   TIMESTAMPTZ(3) NOT NULL,
  updated_at   TIMESTAMPTZ(3) NOT NULL,
  source       VARCHAR(16)   NOT NULL DEFAULT 'console',
  key_hash     VARCHAR(64)   NOT NULL DEFAULT '',
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_provider_credential ON provider_credential (company_id, provider_key, deleted, priority);

-- JdbcUsageStore / PgTurnTimingStore: one row per chat turn's stages, and per-tool times as "name\tcount\tms" lines.
CREATE TABLE turn_timing (
  company_id  VARCHAR(64)  NOT NULL,
  message_id  VARCHAR(64)  NOT NULL,
  session_id  VARCHAR(64)  NOT NULL,
  label       VARCHAR(32)  NOT NULL DEFAULT '',
  started_at  TIMESTAMPTZ(3) NOT NULL,
  finished_at TIMESTAMPTZ(3) NOT NULL,
  prep_ms     BIGINT       NOT NULL,
  startup_ms  BIGINT       NOT NULL,
  model_ms    BIGINT       NOT NULL,
  tools_ms    BIGINT       NOT NULL,
  output_ms   BIGINT       NOT NULL,
  retry_ms    BIGINT       NOT NULL,
  save_ms     BIGINT       NOT NULL,
  attempts    INTEGER      NOT NULL,
  tools       TEXT,
  dispatch_ms BIGINT       NOT NULL DEFAULT 0,
  PRIMARY KEY (company_id, message_id)
);
CREATE INDEX idx_turn_timing_session ON turn_timing (company_id, session_id, started_at);
