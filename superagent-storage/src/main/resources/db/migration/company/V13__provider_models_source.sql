-- Where each CLI's model list came from (e.g. "codex debug models", "GET /v1/models"): kept with the list so every
-- router shows the same source, not only the one that fetched it.

ALTER TABLE model_provider ADD COLUMN models_source VARCHAR(255) NOT NULL DEFAULT '';
