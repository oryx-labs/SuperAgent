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
}
