-- Outbound channel messages go out directly now: no approval step, no proposed / rejected states.
-- Rows that were waiting for approval or turned down are dropped; neither was ever sent.
-- The tenant policy binds the owning role too (FORCE ROW LEVEL SECURITY) and a migration runs with no company
-- set, so the delete below would reach nothing: lift it for the delete, then put it back.
ALTER TABLE channel_outbox NO FORCE ROW LEVEL SECURITY;
DELETE FROM channel_outbox WHERE status IN ('proposed', 'rejected');
ALTER TABLE channel_outbox FORCE ROW LEVEL SECURITY;
ALTER TABLE channel_outbox DROP COLUMN IF EXISTS approved;
