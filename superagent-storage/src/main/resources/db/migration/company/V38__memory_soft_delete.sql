-- Memory is a company asset: deleting never removes the row. Every memory table keeps a delete mark (when, by whom,
-- why); default reads leave marked rows out, and only trace reads see them.

ALTER TABLE memory_fact
  ADD COLUMN deleted_at TIMESTAMPTZ(3),
  ADD COLUMN deleted_by VARCHAR(128),
  ADD COLUMN delete_reason VARCHAR(255);
CREATE INDEX idx_memory_fact_deleted ON memory_fact (company_id, deleted_at) WHERE deleted_at IS NOT NULL;

ALTER TABLE memory_summary
  ADD COLUMN deleted_at TIMESTAMPTZ(3),
  ADD COLUMN deleted_by VARCHAR(128),
  ADD COLUMN delete_reason VARCHAR(255);
CREATE INDEX idx_memory_summary_deleted ON memory_summary (company_id, deleted_at) WHERE deleted_at IS NOT NULL;

ALTER TABLE memory_digest
  ADD COLUMN deleted_at TIMESTAMPTZ(3),
  ADD COLUMN deleted_by VARCHAR(128),
  ADD COLUMN delete_reason VARCHAR(255);
CREATE INDEX idx_memory_digest_deleted ON memory_digest (company_id, deleted_at) WHERE deleted_at IS NOT NULL;

ALTER TABLE agent_session_state
  ADD COLUMN deleted_at TIMESTAMPTZ(3),
  ADD COLUMN deleted_by VARCHAR(128),
  ADD COLUMN delete_reason VARCHAR(255);
CREATE INDEX idx_agent_session_state_deleted ON agent_session_state (company_id, deleted_at)
  WHERE deleted_at IS NOT NULL;
