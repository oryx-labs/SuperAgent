package com.superagent.core.companymcp;

import java.time.Instant;

/** One call of a company MCP tool: who, which tool, whether it was allowed, how it went and how long it took. */
public record CompanyMcpCall(String id, String systemId, String operationId, String tool, String userId,
                             String agentId, String runKind, boolean allowed, String reason, String status,
                             Integer httpStatus, long durationMs, String paramsDigest, Instant createdAt, String confirmedBy) {

    public static final String STATUS_OK = "ok";
    public static final String STATUS_DENIED = "denied";
    public static final String STATUS_ERROR = "error";
}
