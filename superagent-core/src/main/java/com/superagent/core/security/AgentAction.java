package com.superagent.core.security;

import java.time.Instant;

/**
 * One thing an Agent did on an outside system, or one operation that was refused. Recorded centrally where tools
 * run; carries who it was for, which agent, where it came from (chat/task/session/run), the system and tool, whether
 * it read or wrote, a readable description of the target (never the content), how it turned out and why.
 * {@code credential}: {@code personal} (the employee's own authorization) or {@code shared} (company credentials).
 */
public record AgentAction(String id, Instant at, String userId, String agentId, String runKind, String sessionId,
                          String taskId, String runId, String system, String tool, String access, String target,
                          String outcome, String reason, String credential) {

    public static final String READ = "read";
    public static final String WRITE = "write";
    public static final String OK = "ok";
    public static final String FAILED = "failed";
    public static final String DENIED = "denied";
    public static final String BLOCKED = "blocked";
    public static final String CONFIRMED = "confirmed";
    public static final String PERSONAL = "personal";
    public static final String SHARED = "shared";
}
