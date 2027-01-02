package com.superagent.core.security;

import java.util.Set;

/**
 * The security context of one execution (docs/superagent-agent-security.html §5.1): who it is for and what it may
 * do, gathered in one value instead of being re-derived at signing, scheduling, starting and tool calls.
 *
 * @param companyId  the company the run belongs to (TenantContext only ever expresses the company)
 * @param delegate   the person the run is for; on a shared agent it is the member who spoke, not the agent's owner
 * @param credential the credential identity the run acts with ({@code company}, {@code shared}, {@code personal})
 * @param agentId    the agent, when the run belongs to one
 * @param taskId     the task, when the run is a task turn
 * @param step       the task step, when there is one
 * @param runId      the run's own id (model run id or process run key)
 * @param scope      resources and operations this execution may touch (null: not narrowed); stored on the server
 *                   and intersected with the current rules before use
 */
public record RunContext(String companyId, String delegate, String credential, String agentId, String taskId,
                         String step, String runId, Set<String> scope) {

    public static final String CREDENTIAL_COMPANY = "company";
    public static final String CREDENTIAL_SHARED = "shared";
    public static final String CREDENTIAL_PERSONAL = "personal";
    /** A scope that deliberately allows everything: a caller must spell it out, never get it by leaving scope null. */
    public static final Set<String> ANY = Set.of("*");

    public RunContext {
        scope = scope == null ? null : Set.copyOf(scope);
    }

    public RunContext withScope(Set<String> narrowed) {
        return new RunContext(companyId, delegate, credential, agentId, taskId, step, runId,
                narrowed == null ? null : Set.copyOf(narrowed));
    }

    /**
     * Whether {@code operation} is within the scope: its exact name, a prefix that ends in its own delimiter
     * ({@code inbox_} allows {@code inbox_search}, as a grant's tool groups are written), or a name on a delimiter
     * boundary ({@code mcp__server} allows {@code mcp__server__tool} but not {@code mcp__server2}). No scope is refused
     * (fail closed); unrestricted callers say so with {@link #ANY}.
     */
    public boolean allows(String operation) {
        if (scope == null || operation == null) {
            return false;
        }
        for (String s : scope) {
            if (s == null || s.isEmpty()) {
                continue;
            }
            if ("*".equals(s) || operation.equals(s)) {
                return true;
            }
            if (s.endsWith("_") || s.endsWith(".")) {
                if (operation.startsWith(s)) {
                    return true;
                }
            } else if (operation.startsWith(s + "__") || operation.startsWith(s + ".")) {
                return true;
            }
        }
        return false;
    }

    /** Whether the scope allows {@code operation} under the current rules: the intersection of both. */
    public boolean allows(String operation, java.util.function.Predicate<String> currentRule) {
        return allows(operation) && (currentRule == null || currentRule.test(operation));
    }
}
