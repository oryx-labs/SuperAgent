-- The isolation level the operator wants this Worker's runs to use; null: follow the platform default
-- (system setting isolation.default-level). What the Worker can actually run is reported in its info (supported).

ALTER TABLE worker ADD COLUMN desired_isolation VARCHAR(32);
