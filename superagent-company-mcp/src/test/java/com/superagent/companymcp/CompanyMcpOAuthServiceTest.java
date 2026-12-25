package com.superagent.companymcp;

import com.superagent.core.companymcp.CompanyMcpCredential;
import com.superagent.core.companymcp.CompanyMcpCredentialStore;
import com.superagent.core.companymcp.CompanyMcpSystem;
import com.superagent.core.companymcp.CompanyMcpSystemStore;
import com.superagent.core.security.SecretCipher;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CompanyMcpOAuthServiceTest {

    private static final String COMPANY = "c-cmcp-oauth";
    private static final Instant NOW = Instant.parse("2026-12-22T10:00:00Z");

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
    private final SecretCipher cipher = mock(SecretCipher.class);
    private final List<Map<String, String>> grants = new ArrayList<>();
    private CompanyMcpOAuthService.Tokens answer;
    private IOException failure;

    private final CompanyMcpOAuthService oauth = new CompanyMcpOAuthService(systems, credentials, cipher) {
        @Override
        CompanyMcpOAuthService.Tokens requestTokens(CompanyMcpOAuthApp app, Map<String, String> grant)
                throws IOException {
            grants.add(grant);
            if (failure != null) {
                throw failure;
            }
            return answer;
        }
    };

    CompanyMcpOAuthServiceTest() {
        when(cipher.encrypt(anyString())).thenAnswer(i -> "enc:" + i.getArgument(0));
        when(cipher.decrypt(anyString())).thenAnswer(i -> ((String) i.getArgument(0)).substring(4));
        String config = CompanyMcpOAuthApp.into(null, new CompanyMcpOAuthApp("https://idp.example.com/authorize",
                "https://idp.example.com/token", "app", "enc:secret", "read write"));
        systems.save(new CompanyMcpSystem("s1", "工单", null, null, "https://tickets.example.com/api",
                CompanyMcpSystem.AUTH_OAUTH, null, config, true, "root", "root", NOW, NOW));
    }

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    @Test
    void aSignInIsBoundToWhoStartedItAndStoresTheirTokensEncrypted() {
        TenantContext.run(COMPANY, () -> {
            Map<String, String> q = query(oauth.authorizeUrl("s1", "ada", "https://sa.example.com/"));
            assertThat(q).containsEntry("client_id", "app").containsEntry("code_challenge_method", "S256")
                    .containsEntry("redirect_uri", "https://sa.example.com" + CompanyMcpOAuthService.CALLBACK_PATH)
                    .containsEntry("scope", "read write");

            // Someone else can't finish ada's sign-in, and a state is good once.
            assertThatThrownBy(() -> oauth.callback("code", q.get("state"), "bob"))
                    .isInstanceOf(CompanyMcpOAuthException.class).hasMessage("invalid_state");

            Map<String, String> again = query(oauth.authorizeUrl("s1", "ada", "https://sa.example.com"));
            answer = new CompanyMcpOAuthService.Tokens("access-1", "refresh-1", Instant.now().plusSeconds(3600));
            assertThat(oauth.callback("code-1", again.get("state"), "ada")).isEqualTo("s1");
            assertThat(grants.get(0)).containsEntry("grant_type", "authorization_code").containsEntry("code", "code-1")
                    .doesNotContainKey("client_secret");
            assertThat(CompanyMcpOAuthService.challenge(grants.get(0).get("code_verifier")))
                    .isEqualTo(again.get("code_challenge"));
            CompanyMcpCredential cred = credentials.find("s1", "ada").orElseThrow();
            assertThat(cred.secretCipher()).isEqualTo("enc:access-1");
            assertThat(cred.refreshCipher()).isEqualTo("enc:refresh-1");
            assertThat(cred.expiresAt()).isNotNull();
            assertThat(oauth.accessToken(systems.find("s1").orElseThrow(), "ada")).contains("access-1");
        });
    }

    @Test
    void anExpiringTokenIsRenewedWithTheStoredRefreshTokenAndARefusalRemovesTheAuthorization() {
        TenantContext.run(COMPANY, () -> {
            CompanyMcpSystem system = systems.find("s1").orElseThrow();
            credentials.save(new CompanyMcpCredential("s1", "ada", "enc:old-access", null, NOW, "enc:old-refresh",
                    Instant.now().plusSeconds(30))); // inside the renew-ahead window
            answer = new CompanyMcpOAuthService.Tokens("access-2", null, Instant.now().plusSeconds(3600));
            assertThat(oauth.accessToken(system, "ada")).contains("access-2");
            assertThat(grants.get(0)).containsEntry("grant_type", "refresh_token")
                    .containsEntry("refresh_token", "old-refresh");
            // the server kept the refresh token: it is kept too
            assertThat(credentials.find("s1", "ada").orElseThrow().refreshCipher()).isEqualTo("enc:old-refresh");

            grants.clear();
            credentials.save(new CompanyMcpCredential("s1", "ada", "enc:old-access", null, NOW, "enc:old-refresh",
                    Instant.now().minusSeconds(5)));
            failure = new CompanyMcpOAuthService.TokenRefusedException("invalid_grant");
            assertThat(oauth.accessToken(system, "ada")).isEmpty();
            assertThat(credentials.find("s1", "ada")).isEmpty(); // has to sign in again
        });
    }

    @Test
    void systemsThatDoNotUseOAuthOrHaveNoAppCannotBeAuthorized() {
        TenantContext.run(COMPANY, () -> {
            systems.save(new CompanyMcpSystem("s2", "令牌系统", null, null, "https://t.example",
                    CompanyMcpSystem.AUTH_PERSONAL_TOKEN, null, null, true, "root", "root", NOW, NOW));
            systems.save(new CompanyMcpSystem("s3", "未配置", null, null, "https://o.example",
                    CompanyMcpSystem.AUTH_OAUTH, null, "{}", true, "root", "root", NOW, NOW));
            assertThatThrownBy(() -> oauth.authorizeUrl("s2", "ada", "https://sa.example.com"))
                    .isInstanceOf(CompanyMcpOAuthException.class).hasMessage("not_oauth");
            assertThatThrownBy(() -> oauth.authorizeUrl("s3", "ada", "https://sa.example.com"))
                    .isInstanceOf(CompanyMcpOAuthException.class).hasMessage("not_configured");
            assertThatThrownBy(() -> oauth.authorizeUrl("nope", "ada", "https://sa.example.com"))
                    .isInstanceOf(CompanyMcpOAuthException.class).hasMessage("unknown_system");
        });
    }

    private static Map<String, String> query(String url) {
        Map<String, String> out = new LinkedHashMap<>();
        String q = URI.create(url).getRawQuery();
        for (String pair : q.split("&")) {
            String[] kv = pair.split("=", 2);
            out.put(URLDecoder.decode(kv[0], StandardCharsets.UTF_8),
                    URLDecoder.decode(kv.length > 1 ? kv[1] : "", StandardCharsets.UTF_8));
        }
        return out;
    }
}
