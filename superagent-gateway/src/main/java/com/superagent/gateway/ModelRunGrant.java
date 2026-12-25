package com.superagent.gateway;

import com.superagent.core.gateway.RunAttribution;

import java.time.Instant;

/**
 * Server-side record for one opaque run token. The CLI never sees companyId or the pool key. {@code userKeyId} is
 * the internal key of the person the run is for: revoking or rotating that key ends this token. {@code attribution}
 * says what the run is for (task, agent, session, message, step), so the gateway's settlement rows land under the
 * same task / agent as the CLI's own tokens.
 */
public record ModelRunGrant(
        String token,
        String companyId,
        String payerUserId,
        String userKeyId,
        String turnId,
        String runId,
        String cli,
        String model,
        RunAttribution attribution,
        Instant expiresAt,
        boolean revoked,
        /** The models this run may call: its own plus the small helpers of its family (e.g. Claude Code's Haiku). */
        java.util.Set<String> allowedModels) {

    public ModelRunGrant {
        attribution = attribution == null ? RunAttribution.NONE : attribution;
        allowedModels = allowedModels == null ? java.util.Set.of() : java.util.Set.copyOf(allowedModels);
    }

    public ModelRunGrant(String token, String companyId, String payerUserId, String userKeyId, String turnId,
                         String runId, String cli, String model, RunAttribution attribution, Instant expiresAt,
                         boolean revoked) {
        this(token, companyId, payerUserId, userKeyId, turnId, runId, cli, model, attribution, expiresAt, revoked,
                model == null || model.isBlank() ? java.util.Set.of() : java.util.Set.of(model));
    }

    public ModelRunGrant revoke() {
        return new ModelRunGrant(token, companyId, payerUserId, userKeyId, turnId, runId, cli, model, attribution,
                expiresAt, true, allowedModels);
    }

    public boolean usable(Instant now) {
        return !revoked && now.isBefore(expiresAt);
    }
}
