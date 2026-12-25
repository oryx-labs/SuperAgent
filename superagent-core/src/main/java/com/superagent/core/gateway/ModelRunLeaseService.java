package com.superagent.core.gateway;

import java.time.Duration;

/**
 * Issues and revokes per-run tokens that authorize a CLI to call the model gateway.
 * Implementations live in {@code superagent-gateway}; chat/task call this port from core. The default one keeps tokens in
 * memory; a signed-token or database-backed implementation can stand in for it where the agent runs in a sandbox that
 * cannot share the control plane's JVM.
 */
public interface ModelRunLeaseService {

    /**
     * Whether the gateway proxies this CLI's wire protocol (Anthropic / OpenAI). Every such run talks to the
     * gateway with a run token; the others (a protocol the gateway cannot proxy) keep the direct path.
     */
    boolean serves(String cli);

    /**
     * Opens a lease for one CLI process. Uses {@link com.superagent.core.tenant.TenantContext}
     * for the company. {@code turnId} is the chat {@code userMessageId} or the automation {@code taskId}.
     */
    ModelRunLease issue(String turnId, String runId, String payerUserId, String cli, String model, Duration ttl);

    /**
     * The same, with what the run is for ({@code agentId, taskId, sessionId, messageId, step}): the gateway's
     * settlement rows then show under the same task / agent as the CLI's own tokens. Implementations that don't
     * keep it yet fall back to the plain {@link #issue(String, String, String, String, String, Duration)}.
     */
    default ModelRunLease issue(String turnId, String runId, String payerUserId, String cli, String model, Duration ttl,
                                RunAttribution attribution) {
        return issue(turnId, runId, payerUserId, cli, model, ttl);
    }

    /**
     * A lease for one small call the control plane itself makes ({@code ModelApi}: judging difficulty, summaries,
     * tags): the gateway's own address ({@link ModelRunLease#gatewayBaseUrl()}, not the {@code ${model-gateway}}
     * placeholder) and a run token bound to the control plane. Null when the gateway doesn't serve this call (a
     * protocol it doesn't proxy) — the caller keeps its direct path.
     */
    default ModelRunLease issueLocal(String turnId, String runId, String payerUserId, String cli, String model,
                                     Duration ttl, RunAttribution attribution) {
        return null;
    }

    /** Revokes one token immediately (e.g. after {@code runOnce}). */
    void revoke(String token);

    /** Revokes every token issued for this run id. */
    void revokeRun(String runId);

    /** Ends every live token of this agent's runs (e.g. when the agent is suspended); returns how many. */
    default int revokeByAgent(String agentId) {
        return 0;
    }

    /** Ends every live token this person's runs hold in {@code companyId} (e.g. when they leave); returns how many. */
    default int revokeByPayer(String companyId, String userId) {
        return 0;
    }

    /**
     * A CLI taken back after a restart still holds the token it started with (stored only as {@code standingHash}):
     * it stands for {@code token}, this turn's, and is good on {@code worker}, where that CLI runs.
     */
    default void standIn(String standingHash, String token, String worker) {
    }
}
