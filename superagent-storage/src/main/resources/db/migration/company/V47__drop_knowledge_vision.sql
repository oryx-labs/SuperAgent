-- Images and scanned PDFs are no longer read by a vision model; images and scans are indexed by name only.
-- The tenant policy binds the owning role too (FORCE ROW LEVEL SECURITY) and a migration runs with no company
-- set, so the delete below would reach nothing: lift it for the delete, then put it back.
ALTER TABLE system_setting NO FORCE ROW LEVEL SECURITY;
DELETE FROM system_setting WHERE setting_key = 'knowledge.vision';
ALTER TABLE system_setting FORCE ROW LEVEL SECURITY;
