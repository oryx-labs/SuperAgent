-- The trash: deleting a file keeps its content for a retention period and records when it was deleted, so it can
-- be restored or purged by age. Purging removes the row and its content; existing rows (deleted before this) have
-- no deletion time and are left for an explicit purge.
ALTER TABLE work_file ADD COLUMN deleted_at TIMESTAMPTZ(3);
CREATE INDEX idx_work_file_deleted ON work_file (company_id, deleted, deleted_at);
