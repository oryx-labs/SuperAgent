package com.superagent.companymcp;

import com.superagent.core.companymcp.CompanyMcpCredential;
import com.superagent.core.companymcp.CompanyMcpCredentialStore;
import com.superagent.core.companymcp.CompanyMcpSystem;
import com.superagent.core.companymcp.CompanyMcpSystemStore;
import com.superagent.core.security.SecretCipher;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Employees' own connections to company MCP systems: who needs one, connecting, disconnecting, and what never shows. */
class CompanyMcpConnectionsTest {

    private static final Instant NOW = Instant.parse("2026-12-20T10:00:00Z");

    private static final class Systems implements CompanyMcpSystemStore {
        final Map<String, CompanyMcpSystem> rows = new LinkedHashMap<>();
        @Override public List<CompanyMcpSystem> list() { return List.copyOf(rows.values()); }
        @Override public Optional<CompanyMcpSystem> find(String id) { return Optional.ofNullable(rows.get(id)); }
        @Override public CompanyMcpSystem save(CompanyMcpSystem s) { rows.put(s.id(), s); return s; }
        @Override public void delete(String id) { rows.remove(id); }
    }

    private static final class Credentials implements CompanyMcpCredentialStore {
        final Map<String, CompanyMcpCredential> rows = new ConcurrentHashMap<>();
        private static String k(String systemId, String owner) { return systemId + "|" + owner; }
        @Override public Optional<CompanyMcpCredential> find(String systemId, String owner) {
            return Optional.ofNullable(rows.get(k(systemId, owner)));
        }
        @Override public List<CompanyMcpCredential> list(String systemId) {
            return rows.values().stream().filter(c -> c.systemId().equals(systemId)).toList();
        }
        @Override public void save(CompanyMcpCredential c) { rows.put(k(c.systemId(), c.owner()), c); }
        @Override public void delete(String systemId, String owner) { rows.remove(k(systemId, owner)); }
        @Override public void deleteAll(String systemId) { rows.values().removeIf(c -> c.systemId().equals(systemId)); }
        @Override public void deleteByOwner(String owner) { rows.values().removeIf(c -> c.owner().equals(owner)); }
    }

    private final Systems systems = new Systems();
    private final Credentials credentials = new Credentials();
    private CompanyMcpConnections connections;

    @BeforeEach
    void setUp() {
        TenantContext.set("acme");
        connections = new CompanyMcpConnections(credentials, systems);
        SecretCipher cipher = mock(SecretCipher.class);
        when(cipher.encrypt("my-token")).thenReturn("c:mine");
        connections.setCipher(cipher);
        systems.save(new CompanyMcpSystem("s1", "工单", "说明", "tickets", "https://tickets.example",
                CompanyMcpSystem.AUTH_BEARER, "c:tok", null, true, "root", "root", NOW, NOW));
        systems.save(new CompanyMcpSystem("s2", "个人系统", null, null, "https://mine.example",
                CompanyMcpSystem.AUTH_PERSONAL_TOKEN, null, null, true, "root", "root", NOW, NOW));
        systems.save(new CompanyMcpSystem("s3", "混合系统", null, null, "https://mix.example",
                CompanyMcpSystem.AUTH_SHARED_AND_PERSONAL, "c:tok", null, true, "root", "root", NOW, NOW));
        systems.save(new CompanyMcpSystem("s4", "草稿", null, null, "https://draft.example",
                CompanyMcpSystem.AUTH_BEARER, "c:tok", null, false, "root", "root", NOW, NOW));
    }

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    @Test
    void employeesSeeEnabledSystemsAndOnlyPersonalOnesNeedTheirOwnToken() {
        var list = connections.list("u1");
        assertThat(list).extracting(c -> c.id()).containsExactly("s1", "s2", "s3"); // the draft is not shown
        var company = list.get(0);
        assertThat(company.authMethod()).isEqualTo("shared_token");
        assertThat(company.needsAuthorization()).isFalse();
        assertThat(company.authorized()).isTrue();
        var mine = list.get(1);
        assertThat(mine.authMethod()).isEqualTo("personal_token");
        assertThat(mine.needsAuthorization()).isTrue();
        assertThat(mine.authorized()).isFalse(); // not connected yet
        assertThat(list.get(2).authMethod()).isEqualTo("shared_and_personal");

        // Connecting stores the encrypted token; the text never comes back; other employees are unaffected.
        var connected = connections.connect("s2", "u1", " my-token ");
        assertThat(connected.authorized()).isTrue();
        assertThat(credentials.rows.get("s2|u1").secretCipher()).isEqualTo("c:mine");
        assertThat(connected.toString()).doesNotContain("my-token");
        assertThat(connections.list("u2").get(1).authorized()).isFalse();

        var disconnected = connections.disconnect("s2", "u1");
        assertThat(disconnected.authorized()).isFalse();
        assertThat(credentials.rows).isEmpty();
    }

    @Test
    void onlySystemsThatTakeAPersonalTokenAcceptOneAndBlankOrDisabledOnesAreRefused() {
        assertThatThrownBy(() -> connections.connect("s1", "u1", "t"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("不需要个人凭据");
        assertThatThrownBy(() -> connections.connect("s4", "u1", "t"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("没有启用");
        assertThatThrownBy(() -> connections.connect("s2", "u1", "  "))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("请填写");
        assertThatThrownBy(() -> connections.connect("nope", "u1", "t"))
                .isInstanceOf(com.superagent.core.error.NotFoundException.class);
        assertThat(credentials.rows).isEmpty();
    }

    @Test
    void oauthSystemsAreAuthorizedBySigningInNotByTypingAToken() {
        String config = CompanyMcpOAuthApp.into(null, new CompanyMcpOAuthApp("https://idp.example/authorize",
                "https://idp.example/token", "app", null, "read"));
        systems.save(new CompanyMcpSystem("s5", "OAuth 系统", null, null, "https://oauth.example",
                CompanyMcpSystem.AUTH_OAUTH, null, config, true, "root", "root", NOW, NOW));
        systems.save(new CompanyMcpSystem("s6", "缺应用", null, null, "https://oauth2.example",
                CompanyMcpSystem.AUTH_OAUTH, null, "{}", true, "root", "root", NOW, NOW));

        var row = connections.list("u1").stream().filter(c -> c.id().equals("s5")).findFirst().orElseThrow();
        assertThat(row.authMethod()).isEqualTo("oauth");
        assertThat(row.needsAuthorization()).isTrue();
        assertThat(row.oauthConfigured()).isTrue();
        assertThat(row.authorized()).isFalse();
        var noApp = connections.list("u1").stream().filter(c -> c.id().equals("s6")).findFirst().orElseThrow();
        assertThat(noApp.oauthConfigured()).isFalse();

        // A personal token doesn't apply; signing in stores the credential and disconnect removes it.
        assertThatThrownBy(() -> connections.connect("s5", "u1", "tok"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("OAuth");
        credentials.save(new CompanyMcpCredential("s5", "u1", "c:mine", null, NOW, null, Instant.now().plusSeconds(3600)));
        assertThat(connections.list("u1").stream().filter(c -> c.id().equals("s5")).findFirst().orElseThrow()
                .authorized()).isTrue();
        var out = connections.disconnect("s5", "u1");
        assertThat(out.authorized()).isFalse();
        assertThat(credentials.rows).isEmpty();
    }
}
