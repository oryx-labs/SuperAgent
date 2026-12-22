-- Company built-in MCP: an employee's OAuth credential keeps its refresh token (encrypted) and when the access
-- token expires, so calls renew it without asking the person to sign in again.

ALTER TABLE company_mcp_credential ADD COLUMN refresh_cipher TEXT;
ALTER TABLE company_mcp_credential ADD COLUMN expires_at TIMESTAMPTZ(3);
