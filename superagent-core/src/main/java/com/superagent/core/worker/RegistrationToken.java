package com.superagent.core.worker;

import java.time.Instant;

/**
 * A token new Workers register with: any enabled one works, and each Worker registered is given a credential of its
 * own, so a token is needed once per machine. Only its hash is kept. The platform operator's, not a company's.
 */
public record RegistrationToken(String id, String name, String tokenHash, boolean disabled, String createdBy,
                                Instant createdAt, Instant lastUsedAt, String companyId) {

    public RegistrationToken renamed(String newName) {
        return new RegistrationToken(id, newName, tokenHash, disabled, createdBy, createdAt, lastUsedAt, companyId);
    }

    public RegistrationToken withDisabled(boolean nowDisabled) {
        return new RegistrationToken(id, name, tokenHash, nowDisabled, createdBy, createdAt, lastUsedAt, companyId);
    }

    public RegistrationToken usedAt(Instant at) {
        return new RegistrationToken(id, name, tokenHash, disabled, createdBy, createdAt, at, companyId);
    }
}
