package com.superagent.platform.sso;

import java.util.List;

/**
 * Who the identity provider says is signing in: its stable subject and, when it gives one, a display name.
 * {@code groups} are the groups / roles the provider vouches for (null: it said nothing about them).
 */
public record SsoIdentity(String provider, String externalId, String displayName, List<String> groups) {

    public SsoIdentity {
        groups = groups == null ? null : List.copyOf(groups);
    }

    public SsoIdentity(String provider, String externalId, String displayName) {
        this(provider, externalId, displayName, null);
    }
}
