package com.superagent.core.companymcp;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Company MCP write / destructive call confirmations; see {@link CompanyMcpConfirmation}. */
public interface CompanyMcpConfirmationStore {

    void save(CompanyMcpConfirmation c);

    Optional<CompanyMcpConfirmation> find(String id);

    /** The newest confirmation by the same person for the same turn/task, operation and arguments, whatever its status. */
    Optional<CompanyMcpConfirmation> findLatest(String scopeKey, String operationId, String argsHash, String requester);

    /** Pending, unexpired confirmations asked of {@code requester}, for an agent's chat or a task (one of them given). */
    List<CompanyMcpConfirmation> pending(String requester, String agentId, String taskId, Instant now, int limit);

    /** Moves a PENDING confirmation to its decision; false when it was no longer pending (already decided). */
    boolean decide(String id, CompanyMcpConfirmation.Status status, String decidedBy, Instant decidedAt, Instant expiresAt);
}
