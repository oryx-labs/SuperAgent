-- Parent/child requirements (two levels): a child points to its parent's key within the same scope.
-- Null for top-level requirements, so existing rows need no backfill.

ALTER TABLE requirement ADD COLUMN IF NOT EXISTS parent_ref VARCHAR(255);
CREATE INDEX IF NOT EXISTS idx_req_parent ON requirement (company_id, scope_id, parent_ref);
