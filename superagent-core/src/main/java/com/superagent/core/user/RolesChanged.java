package com.superagent.core.user;

/** An admin changed someone's roles: sessions signed in with the old ones no longer count. */
public record RolesChanged(String companyId, String userId) {
}
