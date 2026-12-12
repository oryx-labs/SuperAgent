package com.superagent.core.user;

/** Someone changed (or reset) their password: sessions and tokens issued before it no longer count. */
public record PasswordChanged(String companyId, String userId) {
}
