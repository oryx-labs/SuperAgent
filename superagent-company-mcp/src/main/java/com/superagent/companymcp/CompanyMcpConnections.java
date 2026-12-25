package com.superagent.companymcp;

import com.superagent.api.companymcp.CompanyMcpDtos;
import com.superagent.core.audit.AuditRecorder;
import com.superagent.core.companymcp.CompanyMcpCredential;
import com.superagent.core.companymcp.CompanyMcpCredentialStore;
import com.superagent.core.companymcp.CompanyMcpSystem;
import com.superagent.core.companymcp.CompanyMcpSystemStore;
import com.superagent.core.error.NotFoundException;
import com.superagent.core.security.SecretCipher;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;

/**
 * Employees' own connections to company MCP systems that act as the person (personal token or OAuth;
 * docs/superagent-company-mcp.html §5.5, §16.4): what needs connecting on the Connectors page, and connecting or
 * disconnecting their own token. Only the employee themselves can set or remove it; its text is never returned.
 */
@Service
public class CompanyMcpConnections {

    private final CompanyMcpCredentialStore credentials;
    private final CompanyMcpSystemStore systems;
    private SecretCipher cipher; // null in tests that store no credential
    private AuditRecorder audit; // null in tests

    public CompanyMcpConnections(CompanyMcpCredentialStore credentials, CompanyMcpSystemStore systems) {
        this.credentials = credentials;
        this.systems = systems;
    }

    @Autowired(required = false)
    void setCipher(SecretCipher cipher) {
        this.cipher = cipher;
    }

    @Autowired(required = false)
    void setAudit(AuditRecorder audit) {
        this.audit = audit;
    }

    /** Enabled systems as employees see them on Connectors, with whether they still need their own token. */
    public List<CompanyMcpDtos.Connection> list(String user) {
        return systems.list().stream().filter(CompanyMcpSystem::enabled).map(s -> view(s, user)).toList();
    }

    /** Saves {@code user}'s personal token for a system that acts as the person; it replaces an earlier one. */
    public CompanyMcpDtos.Connection connect(String systemId, String user, String token) {
        CompanyMcpSystem s = require(systemId);
        if (!CompanyMcpSystem.personal(s.authMethod())) {
            throw new IllegalArgumentException("这个系统不需要个人凭据");
        }
        if (CompanyMcpSystem.AUTH_OAUTH.equals(s.authMethod())) {
            throw new IllegalArgumentException("这个系统需要用 OAuth 授权");
        }
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("请填写你的个人令牌");
        }
        if (cipher == null) {
            throw new IllegalStateException("没有可用的加密组件，无法保存凭据");
        }
        credentials.save(new CompanyMcpCredential(systemId, user, cipher.encrypt(token.strip()), null, Instant.now()));
        record(user, "company_mcp.credential.connect", s, "connected");
        return view(s, user);
    }

    /** A departure (or a disabled account) removes every personal credential the person held. */
    @org.springframework.context.event.EventListener
    public void onLeft(com.superagent.core.tenant.EmployeeLeft left) {
        com.superagent.core.tenant.TenantContext.run(left.companyId(), () -> {
            credentials.deleteByOwner(left.userId());
            if (audit != null) {
                audit.record(com.superagent.core.audit.AuditRecorder.SYSTEM, "company_mcp.credential.delete_all",
                        "user", left.userId(), left.userId(), "employee left: personal credentials removed");
            }
        });
    }

    /** Removes {@code user}'s own token; agents stop being able to call the system as them. */
    public CompanyMcpDtos.Connection disconnect(String systemId, String user) {
        CompanyMcpSystem s = require(systemId);
        if (!CompanyMcpSystem.personal(s.authMethod())) {
            throw new IllegalArgumentException("这个系统不需要个人凭据");
        }
        credentials.delete(systemId, user);
        record(user, "company_mcp.credential.disconnect", s, "disconnected");
        return view(s, user);
    }

    private CompanyMcpSystem require(String systemId) {
        CompanyMcpSystem s = systems.find(systemId).orElseThrow(() -> new NotFoundException("系统不存在：" + systemId));
        if (!s.enabled()) {
            throw new IllegalArgumentException("这个系统还没有启用");
        }
        return s;
    }

    private CompanyMcpDtos.Connection view(CompanyMcpSystem s, String user) {
        boolean oauth = CompanyMcpSystem.AUTH_OAUTH.equals(s.authMethod());
        CompanyMcpOAuthApp app = oauth ? CompanyMcpOAuthApp.of(s.configJson()) : null;
        boolean oauthConfigured = app != null && app.usable();
        boolean personal = CompanyMcpSystem.personal(s.authMethod());
        boolean authorized;
        if (oauth) {
            CompanyMcpCredential cred = credentials.find(s.id(), user).orElse(null);
            authorized = oauthConfigured && cred != null && usable(cred);
        } else if (personal) {
            authorized = credentials.find(s.id(), user).isPresent();
        } else {
            authorized = CompanyMcpSystem.AUTH_NONE.equals(s.authMethod())
                    || (s.credentialCipher() != null && !s.credentialCipher().isBlank());
        }
        String auth = CompanyMcpSystem.AUTH_PERSONAL_TOKEN.equals(s.authMethod()) ? "personal_token"
                : CompanyMcpSystem.AUTH_SHARED_AND_PERSONAL.equals(s.authMethod()) ? "shared_and_personal"
                : CompanyMcpSystem.AUTH_OAUTH.equals(s.authMethod()) ? "oauth"
                : CompanyMcpSystem.AUTH_NONE.equals(s.authMethod()) ? "none" : "shared_token";
        return new CompanyMcpDtos.Connection(s.id(), s.name(), s.description(), s.category(), auth, personal,
                authorized, null, true, s.updatedAt(), oauthConfigured);
    }

    /** An OAuth access token that has expired is still usable while its refresh token can renew it. */
    private static boolean usable(CompanyMcpCredential cred) {
        return cred.expiresAt() == null || cred.refreshCipher() != null
                || Instant.now().isBefore(cred.expiresAt());
    }

    private void record(String user, String action, CompanyMcpSystem s, String detail) {
        if (audit != null) {
            audit.record(user, action, "company_mcp_system", s.id(), s.name(), detail);
        }
    }
}
