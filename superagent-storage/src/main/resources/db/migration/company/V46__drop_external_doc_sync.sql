-- External document sync is removed: external bases are searched live, each with the person's own authorisation.
-- Remove documents that were copied into the built-in knowledge index, plus the sync selection and state.
-- The tenant policy binds the owning role too (FORCE ROW LEVEL SECURITY) and a migration runs with no company
-- set, so the delete below would reach nothing: lift it for the delete, then put it back.
ALTER TABLE knowledge_embedding NO FORCE ROW LEVEL SECURITY;
ALTER TABLE knowledge_chunk NO FORCE ROW LEVEL SECURITY;
ALTER TABLE knowledge_source NO FORCE ROW LEVEL SECURITY;
ALTER TABLE system_setting NO FORCE ROW LEVEL SECURITY;

DELETE FROM knowledge_embedding
  WHERE chunk_id IN (SELECT id FROM knowledge_chunk WHERE source_type = 'document');
DELETE FROM knowledge_chunk WHERE source_type = 'document';
DELETE FROM knowledge_source WHERE source_type = 'document';
DELETE FROM system_setting WHERE setting_key IN ('knowledge.doc-sync', 'knowledge.doc-sync.state');

ALTER TABLE knowledge_embedding FORCE ROW LEVEL SECURITY;
ALTER TABLE knowledge_chunk FORCE ROW LEVEL SECURITY;
ALTER TABLE knowledge_source FORCE ROW LEVEL SECURITY;
ALTER TABLE system_setting FORCE ROW LEVEL SECURITY;
