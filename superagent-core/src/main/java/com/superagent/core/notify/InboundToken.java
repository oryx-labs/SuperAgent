package com.superagent.core.notify;

import java.time.Instant;

/**
 * One push address for a company's monitoring system. The token is not a sign-in: it only says which company an
 * inbound alert belongs to, so it can be handed to Alertmanager or any other sender. Only its hash is stored; the
 * plaintext is shown once, when it is issued.
 */
public record InboundToken(
        String id,
        String companyId,
        String name,
        String tokenHash,
        boolean disabled,
        String createdBy,
        Instant createdAt,
        Instant lastUsedAt) {

    public InboundToken used(Instant at) {
        return new InboundToken(id, companyId, name, tokenHash, disabled, createdBy, createdAt, at);
    }

    public InboundToken renamed(String next) {
        return new InboundToken(id, companyId, next, tokenHash, disabled, createdBy, createdAt, lastUsedAt);
    }

    public InboundToken withDisabled(boolean off) {
        return new InboundToken(id, companyId, name, tokenHash, off, createdBy, createdAt, lastUsedAt);
    }
}
