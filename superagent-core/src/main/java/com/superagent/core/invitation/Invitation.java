package com.superagent.core.invitation;

import java.time.Instant;
import java.util.List;

/**
 * An invitation to join the company: a one-time token (stored as a hash) naming the account to make. Nothing exists
 * until it is accepted; then the account is created with the password the person chose.
 */
public record Invitation(
        String id,
        String tokenHash,
        String username,
        String displayName,
        String phone,
        List<String> roles,
        String createdBy,
        Instant createdAt,
        Instant expiresAt,
        Instant acceptedAt,
        String acceptedBy) {

    public boolean open(Instant now) {
        return acceptedAt == null && expiresAt.isAfter(now);
    }

    public Invitation accepted(String userId, Instant when) {
        return new Invitation(id, tokenHash, username, displayName, phone, roles, createdBy, createdAt, expiresAt,
                when, userId);
    }
}
