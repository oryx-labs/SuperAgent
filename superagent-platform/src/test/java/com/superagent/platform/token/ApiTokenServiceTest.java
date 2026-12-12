package com.superagent.platform.token;

import com.superagent.api.account.AccessTokenDto;
import com.superagent.core.tenant.EmployeeLeft;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.token.ApiToken;
import com.superagent.core.token.ApiTokenStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Tokens: the secret is shown once, the hash is what is kept, and a departure takes every way back in away. */
class ApiTokenServiceTest {

    private final Map<String, ApiToken> rows = new LinkedHashMap<>();
    private final ApiTokenService service = new ApiTokenService(new FakeTokens());

    @BeforeEach
    void setUp() {
        TenantContext.set("acme");
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void issuesOnceAndAuthenticatesByTheSecret() {
        ApiTokenService.Issued issued = service.issue("u1", List.of("mcp"), 30, "admin");

        assertThat(issued.plaintext()).startsWith("sa_");
        assertThat(service.list("u1")).singleElement().satisfies(t -> {
            assertThat(t.scopes()).containsExactly("mcp");
            assertThat(t.revokedAt()).isNull();
        });
        assertThat(rows.values()).singleElement().satisfies(t -> {
            assertThat(t.tokenHash()).doesNotContain(issued.plaintext()); // only a hash is stored
            assertThat(t.tokenHash()).hasSize(64);
        });

        assertThat(service.authenticate(issued.plaintext())).isPresent();
        assertThat(service.authenticate(issued.plaintext() + "x")).isEmpty();
        assertThat(rows.values().iterator().next().lastUsedAt()).isNotNull();
    }

    @Test
    void refusesUnknownScopesAndBadExpiry() {
        assertThatThrownBy(() -> service.issue("u1", List.of("root"), 30, "admin"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.issue("u1", List.of("api"), 400, "admin"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void revocationEndsTheTokenAndALeavingEmployeeLosesThemAll() {
        ApiTokenService.Issued first = service.issue("u1", List.of("api"), 30, "admin");
        service.issue("u1", List.of("mcp"), null, "admin");

        service.revoke(service.list("u1").getLast().id(), "u1", "u1");
        assertThat(service.authenticate(first.plaintext())).isPresent(); // the other one still works

        service.onLeft(new EmployeeLeft("acme", "u1"));
        assertThat(service.authenticate(first.plaintext())).isEmpty();
        assertThat(service.list("u1")).allSatisfy(t -> assertThat(t.revokedAt()).isNotNull());
    }

    @Test
    void anExpiredTokenNoLongerAuthenticates() {
        rows.put("t1", new ApiToken("t1", hashOf("sa_expired"), ApiToken.PERSONAL, "u1", null, List.of("mcp"),
                Instant.now().minusSeconds(3600), "u1", Instant.now().minusSeconds(60), null, null));

        assertThat(service.authenticate("sa_expired")).isEmpty();
    }

    private static String hashOf(String plaintext) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(plaintext.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private final class FakeTokens implements ApiTokenStore {
        @Override public ApiToken save(ApiToken token) { rows.put(token.id(), token); return token; }
        @Override public Optional<ApiToken> find(String id) { return Optional.ofNullable(rows.get(id)); }
        @Override public Optional<ApiToken> findByHash(String hash) {
            return rows.values().stream().filter(t -> t.tokenHash().equals(hash)).findFirst();
        }
        @Override public List<ApiToken> listByUser(String userId) {
            return rows.values().stream().filter(t -> t.userId().equals(userId)).toList();
        }
        @Override public void touch(String id, Instant usedAt) {
            rows.computeIfPresent(id, (k, t) -> t.usedAt(usedAt));
        }
        @Override public void delete(String id) { rows.remove(id); }
    }
}
