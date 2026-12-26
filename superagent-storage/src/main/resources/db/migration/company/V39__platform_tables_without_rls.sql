-- Platform tables that carry a company_id are looked up before the company is known (the row itself names it):
-- the inbound alert token, the OAuth handshake state and the open API token. V2's loop turns row-level security on
-- for every table with a company_id column that exists when it runs, which on a fresh database includes these three;
-- take it back off so a new install matches one that was upgraded (where they were added after V2 had run).
DROP POLICY IF EXISTS tenant ON notification_inbound_token;
ALTER TABLE notification_inbound_token DISABLE ROW LEVEL SECURITY;
DROP POLICY IF EXISTS tenant ON oauth_state;
ALTER TABLE oauth_state DISABLE ROW LEVEL SECURITY;
DROP POLICY IF EXISTS tenant ON api_access_token;
ALTER TABLE api_access_token DISABLE ROW LEVEL SECURITY;
