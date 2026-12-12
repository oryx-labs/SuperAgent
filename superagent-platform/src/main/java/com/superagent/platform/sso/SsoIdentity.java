package com.superagent.platform.sso;

/** Who the identity provider says is signing in: its stable subject and, when it gives one, a display name. */
public record SsoIdentity(String provider, String externalId, String displayName) {
}
