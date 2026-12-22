-- A project's command queue (docs/superagent-project.html §9): instructions from channels other than the project
-- chat (bound group messages, requirements, task results, API), each with its source and who sent it. The project
-- SuperAgent reads pending ones in a background round, sorts and merges them into tasks, then marks them handled.

CREATE TABLE project_command (
  company_id   VARCHAR(64)  NOT NULL,
  id           VARCHAR(64)  NOT NULL,
  project_id   VARCHAR(64)  NOT NULL,
  source       VARCHAR(32)  NOT NULL,
  sender       VARCHAR(128),
  content      TEXT         NOT NULL,
  status       VARCHAR(16)  NOT NULL,
  external_key VARCHAR(200),
  created_at   TIMESTAMPTZ(3) NOT NULL,
  handled_at   TIMESTAMPTZ(3),
  PRIMARY KEY (company_id, id)
);
CREATE UNIQUE INDEX uk_project_command_external ON project_command (company_id, project_id, external_key)
  WHERE external_key IS NOT NULL;
CREATE INDEX idx_project_command_project ON project_command (company_id, project_id, status, created_at);

ALTER TABLE project_command ENABLE ROW LEVEL SECURITY;
ALTER TABLE project_command FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant ON project_command
  USING      (company_id = current_setting('app.company_id', true))
  WITH CHECK (company_id = current_setting('app.company_id', true));
