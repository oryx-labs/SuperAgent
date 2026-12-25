package com.superagent.core.requirement;

import java.time.Instant;

/**
 * A proposed change of a requirement's scope (title and description), drafted by the project SuperAgent for a stuck
 * requirement and waiting for the owner to accept or keep the current scope. Decided and skipped ones are kept too,
 * so the same requirement isn't asked again.
 *
 * <p>{@code status}: {@link #PENDING}, {@link #APPROVED}, {@link #REJECTED}, or {@link #SKIPPED} (a review that found
 * nothing worth changing).
 */
public record RequirementScopeProposal(
        String id,
        String scopeId,
        String ref,
        String title,
        String description,
        String reason,
        String status,
        String proposedBy,
        Instant createdAt,
        Instant decidedAt,
        String decidedBy,
        String note) {

    public static final String PENDING = "pending";
    public static final String APPROVED = "approved";
    public static final String REJECTED = "rejected";
    public static final String SKIPPED = "skipped";

    /** The same proposal, decided (or marked as reviewed with nothing to change). */
    public RequirementScopeProposal decided(String outcome, String by, String note, Instant at) {
        return new RequirementScopeProposal(id, scopeId, ref, title, description, reason, outcome, proposedBy,
                createdAt, at, by, note);
    }
}
