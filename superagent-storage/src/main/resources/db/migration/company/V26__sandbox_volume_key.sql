-- The directory a persistent sandbox's volumes live under on its Worker, kept when it is handed to another owner.
-- Existing sandboxes get a key from their company and owner; new ones are given theirs when assigned.
ALTER TABLE sandbox ADD COLUMN volume_key VARCHAR(200);
UPDATE sandbox SET volume_key = company_id || '/' || owner_id WHERE volume_key IS NULL;
ALTER TABLE sandbox ALTER COLUMN volume_key SET NOT NULL;
