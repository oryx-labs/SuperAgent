package com.superagent.knowledge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.knowledge.KnowledgeAuthMode;
import com.superagent.core.knowledge.KnowledgeBase;
import com.superagent.core.knowledge.KnowledgeBaseAuth;
import com.superagent.core.knowledge.KnowledgeBaseStore;
import com.superagent.core.net.EgressGuard;
import com.superagent.core.security.SecretCipher;
import com.superagent.core.tenant.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Each person signs in to an OAuth knowledge base themselves: authorization code with PKCE (S256) against the app the
 * administrator configured on the base. The one-time {@code state} is bound to the company, the base and the person
 * who started, so a callback can only land on that person. Tokens are stored encrypted as their authorisation and
 * renewed with the refresh token shortly before they expire; a refusal means signing in again, never a fallback to
 * anyone else's access.
 */
@Service
public class KnowledgeOAuthService {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeOAuthService.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    public static final String CALLBACK_PATH = "/api/v1/knowledge/oauth/callback";
    private static final Duration STATE_TTL = Duration.ofMinutes(10);
    private static final Duration REFRESH_AHEAD = Duration.ofMinutes(2);
    private static final Duration TIMEOUT = Duration.ofSeconds(15);
    private static final int MAX_BODY = 256 * 1024;

    private final KnowledgeBaseStore store;
    private final SecretCipher cipher;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Pending> pending = new ConcurrentHashMap<>();
    /** One-time handshake states in the database when wired, so the callback can land on any router. */
    private com.superagent.core.auth.OAuthStateStore states;
    private static final String STATE_KIND = "knowledge";
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setStates(com.superagent.core.auth.OAuthStateStore states) {
        this.states = states;
    }

    /** One refresh at a time per authorisation: a refresh token may be good for one use only. */
    private final Map<String, Object> refreshLocks = new ConcurrentHashMap<>();
    private EgressGuard egress = EgressGuard.PUBLIC_ONLY; // tests point it elsewhere

    private record Pending(String company, String baseId, String owner, String redirectUri, String verifier,
                           Instant createdAt) {
    }

    /** What a token endpoint answered. */
    record Tokens(String access, String refresh, Instant expiresAt) {
    }

    public KnowledgeOAuthService(KnowledgeBaseStore store, SecretCipher cipher) {
        this.store = store;
        this.cipher = cipher;
    }

    void setEgress(EgressGuard egress) {
        this.egress = egress;
    }

    /** Where to send the person to sign in; {@code baseUrl} is how their browser reaches this server. */
    public String authorizeUrl(String baseId, String owner, String baseUrl) {
        KnowledgeBase base = oauthBase(baseId);
        KnowledgeOAuthApp app = KnowledgeOAuthApp.of(base.config());
        purge();
        String state = token(32);
        String verifier = token(48);
        String redirectUri = trimSlash(baseUrl) + CALLBACK_PATH;
        Pending p = new Pending(TenantContext.require(), base.id(), owner, redirectUri, verifier, Instant.now());
        if (states != null) {
            states.save(new com.superagent.core.auth.OAuthStateStore.State(state, STATE_KIND, p.company(),
                    json(p), p.createdAt().plus(STATE_TTL), p.createdAt()));
        } else {
            pending.put(state, p);
        }
        Map<String, String> q = new LinkedHashMap<>();
        q.put("response_type", "code");
        q.put("client_id", app.clientId());
        q.put("redirect_uri", redirectUri);
        q.put("state", state);
        q.put("code_challenge", challenge(verifier));
        q.put("code_challenge_method", "S256");
        if (app.scopes() != null) {
            q.put("scope", app.scopes());
        }
        if (base.endpoint() != null) {
            q.put("resource", base.endpoint()); // RFC 8707, as MCP authorisation asks: the token is for this server
        }
        return app.authorizeUrl() + (app.authorizeUrl().contains("?") ? "&" : "?") + form(q);
    }

    /** Finishes a sign-in for {@code caller}; returns the base now authorised. */
    public String callback(String code, String state, String caller) {
        Pending p = state == null ? null
                : states != null
                        ? states.take(STATE_KIND, state, Instant.now()).map(s -> decode(s.payload())).orElse(null)
                        : pending.remove(state);
        if (p == null || Instant.now().isAfter(p.createdAt().plus(STATE_TTL)) || !p.owner().equals(caller)
                || !p.company().equals(TenantContext.current().orElse(null))) {
            throw new KnowledgeOAuthException("invalid_state");
        }
        if (code == null || code.isBlank()) {
            throw new KnowledgeOAuthException("missing_code");
        }
        KnowledgeBase base = oauthBase(p.baseId());
        KnowledgeOAuthApp app = KnowledgeOAuthApp.of(base.config());
        Map<String, String> body = new LinkedHashMap<>();
        body.put("grant_type", "authorization_code");
        body.put("code", code);
        body.put("redirect_uri", p.redirectUri());
        body.put("code_verifier", p.verifier());
        if (base.endpoint() != null) {
            body.put("resource", base.endpoint());
        }
        Tokens tokens;
        try {
            tokens = requestTokens(app, body);
        } catch (IOException e) {
            log.warn("knowledge base {}: sign-in for {} failed: {}", base.id(), p.owner(), e.getMessage());
            throw new KnowledgeOAuthException("exchange_failed");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new KnowledgeOAuthException("exchange_failed");
        }
        store.saveAuth(auth(base.id(), p.owner(), tokens));
        log.info("knowledge base {} authorised by {} (OAuth)", base.id(), p.owner());
        return base.id();
    }

    /**
     * The access token to search with, renewed first when it is about to expire. Empty when there is none to be had:
     * the refresh was refused (the authorisation is marked expired), or it has run out and the server can't be
     * reached right now.
     */
    Optional<String> accessToken(KnowledgeBase base, KnowledgeBaseAuth auth) {
        if (!dueForRefresh(auth)) {
            return decrypt(auth.credentialRef());
        }
        synchronized (refreshLocks.computeIfAbsent(base.id() + "/" + auth.owner(), k -> new Object())) {
            KnowledgeBaseAuth current = store.auth(base.id(), auth.owner()).orElse(null);
            if (current == null || !KnowledgeBaseAuth.OK.equals(current.status())) {
                return Optional.empty();
            }
            if (!dueForRefresh(current)) {
                return decrypt(current.credentialRef()); // another search renewed it meanwhile
            }
            KnowledgeOAuthApp app = KnowledgeOAuthApp.of(base.config());
            Optional<String> refresh = current.refreshRef() == null ? Optional.empty() : decrypt(current.refreshRef());
            if (refresh.isEmpty() || app == null || !app.usable()) {
                return stillValid(current) ? decrypt(current.credentialRef()) : expire(current);
            }
            Map<String, String> body = new LinkedHashMap<>();
            body.put("grant_type", "refresh_token");
            body.put("refresh_token", refresh.get());
            if (base.endpoint() != null) {
                body.put("resource", base.endpoint());
            }
            try {
                Tokens tokens = requestTokens(app, body);
                // A server may keep the refresh token as it was and not send it again.
                Tokens kept = tokens.refresh() != null ? tokens
                        : new Tokens(tokens.access(), refresh.get(), tokens.expiresAt());
                store.saveAuth(auth(base.id(), current.owner(), kept));
                return Optional.of(tokens.access());
            } catch (TokenRefusedException e) {
                log.info("knowledge base {}: {} has to sign in again ({})", base.id(), current.owner(), e.getMessage());
                return expire(current);
            } catch (IOException e) {
                log.warn("knowledge base {}: couldn't renew {}'s token: {}", base.id(), current.owner(), e.getMessage());
                return stillValid(current) ? decrypt(current.credentialRef()) : Optional.empty();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Optional.empty();
            }
        }
    }

    /** Whether an expired access token can still be renewed without the person (so it isn't "expired" to them). */
    static boolean renewable(KnowledgeBaseAuth auth) {
        return auth.refreshRef() != null && !auth.refreshRef().isBlank();
    }

    // --- the token endpoint ---

    /** The server said no to the grant (400 / 401): the person has to sign in again. */
    static final class TokenRefusedException extends IOException {
        TokenRefusedException(String message) {
            super(message);
        }
    }

    /** Overridable in tests; otherwise a form POST to the app's token URL. */
    Tokens requestTokens(KnowledgeOAuthApp app, Map<String, String> grant) throws IOException, InterruptedException {
        String url = app.tokenUrl();
        if (url == null || !url.toLowerCase(Locale.ROOT).startsWith("https://")) {
            throw new IOException("token URL must be https");
        }
        egress.check(url); // resolved and checked right before the call; no private / metadata addresses
        Map<String, String> body = new LinkedHashMap<>(grant);
        body.put("client_id", app.clientId());
        if (app.clientSecretCipher() != null) {
            body.put("client_secret", cipher.decrypt(app.clientSecretCipher())); // client_secret_post
        }
        HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT)
                .followRedirects(HttpClient.Redirect.NEVER).build();
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(TIMEOUT)
                .header("content-type", "application/x-www-form-urlencoded")
                .header("accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(form(body))).build();
        HttpResponse<java.io.InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
        String text;
        try (var in = response.body()) {
            text = new String(in.readNBytes(MAX_BODY), StandardCharsets.UTF_8);
        }
        if (response.statusCode() == 400 || response.statusCode() == 401) {
            throw new TokenRefusedException("HTTP " + response.statusCode() + " " + errorOf(text));
        }
        if (response.statusCode() >= 300) {
            throw new IOException("token endpoint returned HTTP " + response.statusCode());
        }
        return parseTokens(text, Instant.now());
    }

    static Tokens parseTokens(String text, Instant now) throws IOException {
        JsonNode node;
        try {
            node = JSON.readTree(text);
        } catch (IOException e) {
            throw new IOException("token endpoint answered no JSON");
        }
        if (node.hasNonNull("error")) {
            throw new TokenRefusedException(node.path("error").asText());
        }
        String access = node.path("access_token").asText("");
        if (access.isBlank()) {
            throw new IOException("token endpoint answered no access_token");
        }
        String refresh = node.path("refresh_token").asText("");
        long expiresIn = node.path("expires_in").asLong(0);
        return new Tokens(access, refresh.isBlank() ? null : refresh, expiresIn > 0 ? now.plusSeconds(expiresIn) : null);
    }

    private static String errorOf(String text) {
        try {
            return JSON.readTree(text).path("error").asText("");
        } catch (IOException e) {
            return "";
        }
    }

    // --- helpers ---

    private KnowledgeBase oauthBase(String baseId) {
        KnowledgeBase base = store.find(baseId).orElseThrow(() -> new KnowledgeOAuthException("unknown_base"));
        if (base.authMode() != KnowledgeAuthMode.OAUTH) {
            throw new KnowledgeOAuthException("not_oauth");
        }
        KnowledgeOAuthApp app = KnowledgeOAuthApp.of(base.config());
        if (app == null || !app.usable()) {
            throw new KnowledgeOAuthException("not_configured");
        }
        return base;
    }

    private KnowledgeBaseAuth auth(String baseId, String owner, Tokens tokens) {
        return new KnowledgeBaseAuth(baseId, owner, KnowledgeBaseAuth.OK, cipher.encrypt(tokens.access()), Instant.now(),
                tokens.expiresAt(), tokens.refresh() == null ? null : cipher.encrypt(tokens.refresh()));
    }

    private Optional<String> expire(KnowledgeBaseAuth auth) {
        store.saveAuth(new KnowledgeBaseAuth(auth.baseId(), auth.owner(), KnowledgeBaseAuth.EXPIRED, null,
                auth.authorizedAt(), auth.expiresAt(), null));
        return Optional.empty();
    }

    private Optional<String> decrypt(String stored) {
        if (stored == null || stored.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(cipher.decrypt(stored));
        } catch (RuntimeException e) {
            return Optional.empty(); // a lost or rotated key is not an authorisation
        }
    }

    private static boolean dueForRefresh(KnowledgeBaseAuth a) {
        return a.expiresAt() != null && Instant.now().plus(REFRESH_AHEAD).isAfter(a.expiresAt());
    }

    private static boolean stillValid(KnowledgeBaseAuth a) {
        return a.expiresAt() == null || Instant.now().isBefore(a.expiresAt());
    }

    private String token(int bytes) {
        byte[] b = new byte[bytes];
        random.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    static String challenge(String verifier) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String form(Map<String, String> values) {
        return values.entrySet().stream()
                .map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "="
                        + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
    }

    private static String trimSlash(String s) {
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }

    private void purge() {
        Instant now = Instant.now();
        if (states != null) {
            states.prune(now);
            return;
        }
        Instant cutoff = now.minus(STATE_TTL);
        pending.values().removeIf(p -> p.createdAt().isBefore(cutoff));
    }

    private String json(Pending p) {
        try {
            return json.writeValueAsString(p);
        } catch (Exception e) {
            throw new IllegalStateException("could not write the sign-in state", e);
        }
    }

    private Pending decode(String payload) {
        try {
            return json.readValue(payload, Pending.class);
        } catch (Exception e) {
            return null;
        }
    }
}
