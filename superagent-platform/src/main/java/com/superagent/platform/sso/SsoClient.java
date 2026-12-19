package com.superagent.platform.sso;

/** One way of signing in through an external identity provider. */
public interface SsoClient {

    /** The key bound in {@code user_identity.provider}: wecom, oidc. */
    String provider();

    /** What the sign-in page calls it. */
    String label();

    /** Configured (and switched on) for the current company. */
    boolean ready();

    String authorizeUrl(String redirectUri, String state);

    SsoIdentity exchange(String code, String redirectUri) throws Exception;

    /**
     * The same, with the PKCE challenge (S256) for this handshake. Clients that don't use PKCE ignore it and answer
     * {@link #authorizeUrl(String, String)}.
     */
    default String authorizeUrl(String redirectUri, String state, String codeChallenge) {
        return authorizeUrl(redirectUri, state);
    }

    /** The same, with the handshake's PKCE verifier. Clients that don't use PKCE ignore it. */
    default SsoIdentity exchange(String code, String redirectUri, String codeVerifier) throws Exception {
        return exchange(code, redirectUri);
    }
}
