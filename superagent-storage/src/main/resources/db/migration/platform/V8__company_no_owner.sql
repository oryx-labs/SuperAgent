-- A company has no owner: its administrators manage it.
ALTER TABLE company DROP COLUMN IF EXISTS owner_user_id;
