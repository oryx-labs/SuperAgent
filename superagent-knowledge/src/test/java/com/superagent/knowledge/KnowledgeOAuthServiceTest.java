package com.superagent.knowledge;

import com.superagent.core.auth.OAuthStateStore;
import com.superagent.core.knowledge.KnowledgeAuthMode;
import com.superagent.core.knowledge.KnowledgeBase;
import com.superagent.core.knowledge.KnowledgeBaseAuth;
import com.superagent.core.knowledge.KnowledgeBaseKind;
import com.superagent.core.security.SecretCipher;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class KnowledgeOAuthServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-03T10:00:00Z");
    private static final String COMPANY = "c-oauth-test";

    private final KnowledgeSearchServiceTest.Bases store = new KnowledgeSearchServiceTest.Bases();
    private final SecretCipher cipher = mock(SecretCipher.class);
    private final List<Map<String, String>> grants = new ArrayList<>();
    private KnowledgeOAuthService.Tokens answer;
    private IOException failure;

    private final KnowledgeOAuthService oauth = new KnowledgeOAuthService(store, cipher) {
        @Override
        Tokens requestTokens(KnowledgeOAuthApp app, Map<String, String> grant) throws IOException {
            grants.add(grant);
            if (failure != null) {
                throw failure;
            }
            return answer;
        }
    };

    KnowledgeOAuthServiceTest() {
        when(cipher.encrypt(anyString())).thenAnswer(i -> "enc:" + i.getArgument(0));
        when(cipher.decrypt(anyString())).thenAnswer(i -> ((String) i.getArgument(0)).substring(4));
        store.save(new KnowledgeBase("kb", "飞书", KnowledgeBaseKind.MCP, "https://kb.example.com/mcp",
                KnowledgeOAuthApp.into(null, new KnowledgeOAuthApp("https://idp.example.com/authorize",
                        "https://idp.example.com/token", "app", "enc:secret", "docs:read")),
                true, KnowledgeAuthMode.OAUTH, "ok", null, null, NOW, NOW));
    }

    @Test
    void aSignInIsBoundToWhoStartedItAndStoresTheirTokensEncrypted() {
        TenantContext.run(COMPANY, () -> {
            Map<String, String> q = query(oauth.authorizeUrl("kb", "ada", "https://sa.example.com/"));
            assertThat(q).containsEntry("client_id", "app").containsEntry("code_challenge_method", "S256")
                    .containsEntry("redirect_uri", "https://sa.example.com" + KnowledgeOAuthService.CALLBACK_PATH)
                    .containsEntry("scope", "docs:read").containsEntry("resource", "https://kb.example.com/mcp");

            // Someone else can't finish ada's sign-in, and a state is good once.
            assertThatThrownBy(() -> oauth.callback("code", q.get("state"), "bob"))
                    .isInstanceOf(KnowledgeOAuthException.class).hasMessage("invalid_state");

            Map<String, String> again = query(oauth.authorizeUrl("kb", "ada", "https://sa.example.com"));
            answer = new KnowledgeOAuthService.Tokens("access-1", "refresh-1", Instant.now().plusSeconds(3600));
            assertThat(oauth.callback("code-1", again.get("state"), "ada")).isEqualTo("kb");
            assertThat(grants.get(0)).containsEntry("grant_type", "authorization_code").containsEntry("code", "code-1");
            assertThat(KnowledgeOAuthService.challenge(grants.get(0).get("code_verifier")))
                    .isEqualTo(again.get("code_challenge"));
            KnowledgeBaseAuth auth = store.auth("kb", "ada").orElseThrow();
            assertThat(auth.credentialRef()).isEqualTo("enc:access-1");
            assertThat(auth.refreshRef()).isEqualTo("enc:refresh-1");
            assertThatThrownBy(() -> oauth.callback("code-1", again.get("state"), "ada"))
                    .isInstanceOf(KnowledgeOAuthException.class);
        });
    }

    @Test
    void aTokenAboutToExpireIsRenewedAndARefusalMeansSigningInAgain() {
        KnowledgeBase base = store.find("kb").orElseThrow();
        store.saveAuth(new KnowledgeBaseAuth("kb", "ada", "ok", "enc:old", NOW, Instant.now().plusSeconds(30),
                "enc:refresh-1"));
        answer = new KnowledgeOAuthService.Tokens("access-2", null, Instant.now().plusSeconds(3600));

        assertThat(oauth.accessToken(base, store.auth("kb", "ada").orElseThrow())).contains("access-2");
        assertThat(grants.get(0)).containsEntry("grant_type", "refresh_token").containsEntry("refresh_token", "refresh-1");
        assertThat(store.auth("kb", "ada").orElseThrow().refreshRef()).isEqualTo("enc:refresh-1"); // kept

        store.saveAuth(new KnowledgeBaseAuth("kb", "ada", "ok", "enc:old", NOW, Instant.now().minusSeconds(5),
                "enc:refresh-1"));
        failure = new KnowledgeOAuthService.TokenRefusedException("invalid_grant");
        assertThat(oauth.accessToken(base, store.auth("kb", "ada").orElseThrow())).isEmpty();
        assertThat(store.auth("kb", "ada").orElseThrow().status()).isEqualTo(KnowledgeBaseAuth.EXPIRED);
    }

    @Test
    void tokenAnswersAreReadOrRefused() throws Exception {
        var tokens = KnowledgeOAuthService.parseTokens(
                "{\"access_token\":\"a\",\"refresh_token\":\"r\",\"expires_in\":60}", NOW);
        assertThat(tokens).isEqualTo(new KnowledgeOAuthService.Tokens("a", "r", NOW.plusSeconds(60)));
        assertThat(KnowledgeOAuthService.parseTokens("{\"access_token\":\"a\"}", NOW).expiresAt()).isNull();
        assertThatThrownBy(() -> KnowledgeOAuthService.parseTokens("{\"error\":\"invalid_grant\"}", NOW))
                .isInstanceOf(KnowledgeOAuthService.TokenRefusedException.class);
    }

    /** The handshake is saved in the shared state store, so the callback can land on another router. */
    @Test
    void aSignInStartedOnOneRouterIsFinishedOnAnother() {
        InMemoryStates states = new InMemoryStates();
        KnowledgeOAuthService first = new KnowledgeOAuthService(store, cipher) {
            @Override
            Tokens requestTokens(KnowledgeOAuthApp app, Map<String, String> grant) {
                return new KnowledgeOAuthService.Tokens("access-1", "refresh-1", Instant.now().plusSeconds(3600));
            }
        };
        KnowledgeOAuthService second = new KnowledgeOAuthService(store, cipher) {
            @Override
            Tokens requestTokens(KnowledgeOAuthApp app, Map<String, String> grant) {
                return new KnowledgeOAuthService.Tokens("access-1", "refresh-1", Instant.now().plusSeconds(3600));
            }
        };
        first.setStates(states);
        second.setStates(states);
        TenantContext.run(COMPANY, () -> {
            Map<String, String> q = query(first.authorizeUrl("kb", "ada", "https://sa.example.com"));
            assertThat(states.saved).containsKey(q.get("state"));
            assertThat(states.saved.get(q.get("state")).kind()).isEqualTo("knowledge");
            assertThat(second.callback("code-1", q.get("state"), "ada")).isEqualTo("kb");
            assertThat(states.saved).isEmpty();
        });
    }

    private static final class InMemoryStates implements OAuthStateStore {
        final Map<String, State> saved = new ConcurrentHashMap<>();

        @Override public void save(State s) { saved.put(s.state(), s); }

        @Override
        public Optional<State> take(String kind, String state, Instant now) {
            State s = saved.get(state);
            if (s == null || !s.kind().equals(kind) || !s.expiresAt().isAfter(now)) {
                return Optional.empty();
            }
            saved.remove(state);
            return Optional.of(s);
        }

        @Override public void prune(Instant now) { saved.values().removeIf(s -> !s.expiresAt().isAfter(now)); }
    }

    private static Map<String, String> query(String url) {
        Map<String, String> out = new HashMap<>();
        for (String pair : URI.create(url).getRawQuery().split("&")) {
            String[] kv = pair.split("=", 2);
            out.put(URLDecoder.decode(kv[0], StandardCharsets.UTF_8), URLDecoder.decode(kv[1], StandardCharsets.UTF_8));
        }
        return out;
    }
}
