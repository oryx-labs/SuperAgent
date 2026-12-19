package com.superagent.core.gateway;

/**
 * What a managed run is for, carried on its run grant so the gateway's settlement rows land under the same task,
 * agent, session and message as the CLI's own tokens ({@link com.superagent.core.usage.UsageContext} besides the
 * payer and the run id). Any field may be null.
 */
public record RunAttribution(String agentId, String taskId, String sessionId, String messageId, String step) {

    public static final RunAttribution NONE = new RunAttribution(null, null, null, null, null);

    public static RunAttribution of(String agentId, String taskId, String sessionId, String messageId, String step) {
        return new RunAttribution(agentId, taskId, sessionId, messageId, step);
    }

    /** From a usage context: everything but who pays and the run id. */
    public static RunAttribution of(com.superagent.core.usage.UsageContext ctx) {
        return ctx == null ? NONE : new RunAttribution(ctx.agentId(), ctx.taskId(), ctx.sessionId(), ctx.messageId(),
                ctx.step());
    }
}
