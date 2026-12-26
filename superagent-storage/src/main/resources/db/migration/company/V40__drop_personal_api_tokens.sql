-- Personal access tokens (api_token) were never accepted by any authentication path and are removed;
-- open API tokens live in platform.api_access_token and are managed under Token management.
DROP TABLE IF EXISTS api_token;
