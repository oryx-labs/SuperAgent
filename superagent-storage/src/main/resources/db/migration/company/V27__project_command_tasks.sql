-- The tasks a project's command-queue round created for a handled command, comma-separated ids (empty for none).
ALTER TABLE project_command ADD COLUMN task_ids VARCHAR(1000);
