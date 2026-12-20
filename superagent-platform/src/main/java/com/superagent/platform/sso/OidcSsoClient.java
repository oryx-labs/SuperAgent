package com.superagent.platform.sso;

import com.fasterxml.jackson.databind.JsonNode;
import com.superagent.platform.integration.IntegrationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

/**
 * A generic OpenID Connect provider (Google, Azure AD, Okta, Keycloak…): the company fills in its issuer and client,
 * the browser is sent to the provider's authorization endpoint, and the subject it comes back with is matched to the
 * binding an administrator made on the user page. Nothing is auto-created or matched by phone or email.
 */
@Component
class OidcSsoClient implements SsoClient {

    private static final Logger log = LoggerFactory.getLogger(OidcSsoClient.class);
    private static final Duration DISCOVERY_TTL = Duration.ofHours(1);

    private final IntegrationService integrations;
    private volatile JsonNode discovery;
    private volatile String discoveredIssuer;
    private volatile Instant discoveredAt = Instant.EPOCH;

    OidcSsoClient(IntegrationService integrations) {
        this.integrations = integrations;
    }

    @Override
    public String provider() {
        return "oidc";
    }

    @Override
    public String label() {
        return integrations.value(IntegrationService.OIDC, "label").filter(s -> !s.isBlank()).orElse("SSO");
    }

    @Override
    public boolean ready() {
        return integrations.ready(IntegrationService.OIDC);
    }

    @Override
    public String authorizeUrl(String redirectUri, String state) {
        return authorizeUrl(redirectUri, state, null);
    }

    @Override
    public String authorizeUrl(String redirectUri, String state, String codeChallenge) {
        JsonNode doc = discovery();
        String endpoint = doc.path("authorization_endpoint").asText(null);
        if (endpoint == null) {
            throw new IllegalStateException("身份提供方没有授权地址");
        }
        String clientId = integrations.value(IntegrationService.OIDC, "clientId").orElseThrow();
        String scopes = scopes();
        return authorizeEndpoint(endpoint, clientId, redirectUri, scopes, state, codeChallenge);
    }

    /** The authorization URL; with a challenge it asks for PKCE (S256), which the token exchange then proves. */
    static String authorizeEndpoint(String endpoint, String clientId, String redirectUri, String scopes, String state,
                                    String codeChallenge) {
        return endpoint + (endpoint.contains("?") ? "&" : "?")
                + "response_type=code&client_id=" + SsoHttp.enc(clientId)
                + "&redirect_uri=" + SsoHttp.enc(redirectUri)
                + "&scope=" + SsoHttp.enc(scopes)
                + "&state=" + SsoHttp.enc(state)
                + (codeChallenge == null || codeChallenge.isBlank() ? ""
                : "&code_challenge=" + SsoHttp.enc(codeChallenge) + "&code_challenge_method=S256");
    }

    @Override
    public SsoIdentity exchange(String code, String redirectUri) throws IOException, InterruptedException {
        return exchange(code, redirectUri, null);
    }

    @Override
    public SsoIdentity exchange(String code, String redirectUri, String codeVerifier)
            throws IOException, InterruptedException {
        JsonNode doc = discovery();
        String tokenEndpoint = doc.path("token_endpoint").asText(null);
        String userinfoEndpoint = doc.path("userinfo_endpoint").asText(null);
        if (tokenEndpoint == null || userinfoEndpoint == null) {
            throw new IOException("身份提供方的发现文档不完整");
        }
        String clientId = integrations.value(IntegrationService.OIDC, "clientId").orElseThrow();
        String secret = integrations.value(IntegrationService.OIDC, "clientSecret").orElseThrow();
        JsonNode token = SsoHttp.postForm(tokenEndpoint, "grant_type=authorization_code"
                + "&code=" + SsoHttp.enc(code)
                + "&redirect_uri=" + SsoHttp.enc(redirectUri)
                + "&client_id=" + SsoHttp.enc(clientId)
                + "&client_secret=" + SsoHttp.enc(secret)
                + (codeVerifier == null || codeVerifier.isBlank() ? ""
                : "&code_verifier=" + SsoHttp.enc(codeVerifier)));
        String accessToken = token.path("access_token").asText(null);
        if (accessToken == null) {
            throw new IOException("身份提供方没有返回 access_token");
        }
        JsonNode me = SsoHttp.get(userinfoEndpoint, Map.of("Authorization", "Bearer " + accessToken));
        String sub = me.path("sub").asText(null);
        if (sub == null || sub.isBlank()) {
            throw new IOException("身份提供方没有返回 sub");
        }
        String name = me.path("name").asText(null);
        return new SsoIdentity(provider(), sub, name == null || name.isBlank() ? null : name, groups(me));
    }

    /**
     * The groups and roles the identity provider vouches for, from its {@code groups} and {@code roles} claims (a list
     * or a space / comma separated string); null when it sends neither, so earlier ones aren't wiped.
     */
    static java.util.List<String> groups(JsonNode me) {
        if (!me.has("groups") && !me.has("roles")) {
            return null;
        }
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        for (String claim : java.util.List.of("groups", "roles")) {
            JsonNode v = me.path(claim);
            if (v.isArray()) {
                v.forEach(x -> {
                    if (x.isTextual() && !x.asText().isBlank()) {
                        out.add(x.asText().strip());
                    }
                });
            } else if (v.isTextual()) {
                for (String part : v.asText().split("[,\\s]+")) {
                    if (!part.isBlank()) {
                        out.add(part.strip());
                    }
                }
            }
        }
        return java.util.List.copyOf(out);
    }

    private String scopes() {
        return integrations.value(IntegrationService.OIDC, "scopes").filter(s -> !s.isBlank())
                .orElse("openid email profile");
    }

    /** The provider's discovery document, cached for an hour; a changed issuer is fetched again at once. */
    private JsonNode discovery() {
        String issuer = integrations.value(IntegrationService.OIDC, "issuer")
                .map(s -> s.endsWith("/") ? s.substring(0, s.length() - 1) : s)
                .orElseThrow(() -> new IllegalStateException("OIDC 未配置 Issuer"));
        JsonNode cached = discovery;
        if (cached != null && issuer.equals(discoveredIssuer) && discoveredAt.plus(DISCOVERY_TTL).isAfter(Instant.now())) {
            return cached;
        }
        try {
            JsonNode doc = SsoHttp.get(issuer + "/.well-known/openid-configuration", Map.of());
            discovery = doc;
            discoveredIssuer = issuer;
            discoveredAt = Instant.now();
            return doc;
        } catch (Exception e) {
            log.warn("OIDC discovery failed for {}: {}", issuer, e.toString());
            throw new IllegalStateException("无法读取身份提供方配置，请检查 Issuer", e);
        }
    }
}
