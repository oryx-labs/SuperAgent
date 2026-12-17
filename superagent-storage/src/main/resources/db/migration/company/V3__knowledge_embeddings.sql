-- Semantics: the knowledge index's embeddings (pgvector), kept apart from the chunks so a model change recomputes
-- them without touching the text index. One row per chunk per model; the dimension is stored so a query only ever
-- compares vectors of its own model and size (different dimensions are different vector spaces).

CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE knowledge_embedding (
  company_id VARCHAR(64)  NOT NULL,
  chunk_id   VARCHAR(64)  NOT NULL,
  model      VARCHAR(128) NOT NULL,
  dim        INTEGER      NOT NULL,
  embedding  vector       NOT NULL,
  updated_at TIMESTAMPTZ(3) NOT NULL,
  PRIMARY KEY (company_id, chunk_id)
);
CREATE INDEX idx_knowledge_embedding_model ON knowledge_embedding (company_id, model, dim);

-- Made after V2 ran its loop, so it states its own policy. A vector is company data like its chunk.
ALTER TABLE knowledge_embedding ENABLE ROW LEVEL SECURITY;
ALTER TABLE knowledge_embedding FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant ON knowledge_embedding
  USING      (company_id = current_setting('app.company_id', true))
  WITH CHECK (company_id = current_setting('app.company_id', true));
