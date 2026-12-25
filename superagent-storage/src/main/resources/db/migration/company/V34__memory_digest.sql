-- L1 of the memory pipeline: what one batch of conversation messages said, written before facts are drawn from it.
-- A long conversation is cut into batches of at most one transcript's worth of text; each batch leaves a digest here
-- and only then moves the summarised-up-to cursor, so no message is silently dropped. Digests still waiting to be
-- folded into facts (PENDING_MERGE) are retried even when there are no new messages.

CREATE TABLE memory_digest (
  company_id      VARCHAR(64) NOT NULL,
  id              VARCHAR(64) NOT NULL,
  scope           VARCHAR(16) NOT NULL,   -- AGENT / TASK / PROJECT / COMPANY
  scope_id        VARCHAR(64) NOT NULL,
  from_at         TIMESTAMPTZ(3) NOT NULL,
  to_at           TIMESTAMPTZ(3) NOT NULL,
  from_message_id VARCHAR(64),
  to_message_id   VARCHAR(64),
  message_count   INTEGER      NOT NULL,
  digest_text     TEXT         NOT NULL,
  status          VARCHAR(16) NOT NULL,   -- PRODUCED / PENDING_MERGE
  created_at      TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, id)
);
CREATE INDEX idx_memory_digest_scope ON memory_digest (company_id, scope, scope_id, to_at DESC);

ALTER TABLE memory_digest ENABLE ROW LEVEL SECURITY;
ALTER TABLE memory_digest FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant ON memory_digest
  USING      (company_id = current_setting('app.company_id', true))
  WITH CHECK (company_id = current_setting('app.company_id', true));
