package com.superagent.storage.jdbc;

import com.superagent.core.companymcp.CompanyMcpCredential;
import com.superagent.core.companymcp.CompanyMcpCredentialStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;
import java.util.Optional;

/** Employees' own credentials for company MCP systems (personal tokens), encrypted. */
public class PgCompanyMcpCredentialStore implements CompanyMcpCredentialStore {

    private final JdbcTemplate jdbc;

    public PgCompanyMcpCredentialStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<CompanyMcpCredential> mapper = (rs, n) -> new CompanyMcpCredential(
            rs.getString("system_id"), rs.getString("owner"), rs.getString("secret_cipher"),
            emptyToNull(rs.getString("account_label")), PgTime.instant(rs, "updated_at"),
            emptyToNull(rs.getString("refresh_cipher")), PgTime.instant(rs, "expires_at"));

    @Override
    public Optional<CompanyMcpCredential> find(String systemId, String owner) {
        return jdbc.query("SELECT * FROM company_mcp_credential WHERE company_id = ? AND system_id = ? AND owner = ?",
                mapper, TenantSchema.company(), systemId, owner).stream().findFirst();
    }

    @Override
    public List<CompanyMcpCredential> list(String systemId) {
        return jdbc.query("SELECT * FROM company_mcp_credential WHERE company_id = ? AND system_id = ?", mapper,
                TenantSchema.company(), systemId);
    }

    @Override
    public void save(CompanyMcpCredential c) {
        jdbc.update("""
                INSERT INTO company_mcp_credential (company_id, system_id, owner, secret_cipher, account_label,
                  updated_at, refresh_cipher, expires_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (company_id, system_id, owner) DO UPDATE SET secret_cipher = EXCLUDED.secret_cipher,
                  account_label = EXCLUDED.account_label, updated_at = EXCLUDED.updated_at,
                  refresh_cipher = EXCLUDED.refresh_cipher, expires_at = EXCLUDED.expires_at
                """, TenantSchema.company(), c.systemId(), c.owner(), c.secretCipher(),
                c.accountLabel() == null ? null : c.accountLabel(), PgTime.ts(c.updatedAt()),
                c.refreshCipher() == null ? null : c.refreshCipher(), PgTime.ts(c.expiresAt()));
    }

    @Override
    public void delete(String systemId, String owner) {
        jdbc.update("DELETE FROM company_mcp_credential WHERE company_id = ? AND system_id = ? AND owner = ?",
                TenantSchema.company(), systemId, owner);
    }

    @Override
    public void deleteByOwner(String owner) {
        jdbc.update("DELETE FROM company_mcp_credential WHERE company_id = ? AND owner = ?",
                TenantSchema.company(), owner);
    }

    @Override
    public void deleteAll(String systemId) {
        jdbc.update("DELETE FROM company_mcp_credential WHERE company_id = ? AND system_id = ?",
                TenantSchema.company(), systemId);
    }

    private static String emptyToNull(String v) {
        return v == null || v.isEmpty() ? null : v;
    }
}
