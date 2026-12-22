-- Permission follow-ups (docs/superagent-permission.html §4.1): OAuth2 client-credentials for a company's PDP.
-- The client secret stays in secret_cipher; these are the non-secret parts of the token request.

ALTER TABLE permission_provider_config ADD COLUMN token_url VARCHAR(1024);
ALTER TABLE permission_provider_config ADD COLUMN client_id VARCHAR(255);
ALTER TABLE permission_provider_config ADD COLUMN scope VARCHAR(512);
