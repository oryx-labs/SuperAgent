package com.superagent.core.companymcp;

import java.time.Instant;

/**
 * A write or destructive company MCP call waiting for its initiator to confirm it (docs/superagent-company-mcp.html
 * §5.10): which system and operation the agent asked for, with what arguments, and who must decide. One record is
 * one turn's authorization for exactly these arguments: a confirmed one lets the same call through again within its
 * expiry, any other arguments need a new confirmation.
 */
public record CompanyMcpConfirmation(String id, String systemId, String operationId, String tool, String risk,
                                     String scopeKey, String argsHash, String paramsDigest, String requester,
                                     String agentId, String sessionId, String messageId, String taskId,
                                     String runKind, Status status, String decidedBy, Instant decidedAt,
                                     Instant createdAt, Instant expiresAt) {

    public enum Status { PENDING, CONFIRMED, CANCELLED, EXPIRED }

    public static final String CONFIRMED_BY_SUPERAGENT = "superagent";

    public boolean expired(Instant now) {
        return !expiresAt.isAfter(now);
    }

    public CompanyMcpConfirmation withStatus(Status next, String by, Instant at, Instant expiresAt) {
        return new CompanyMcpConfirmation(id, systemId, operationId, tool, risk, scopeKey, argsHash, paramsDigest,
                requester, agentId, sessionId, messageId, taskId, runKind, next, by, at, createdAt, expiresAt);
    }
}
