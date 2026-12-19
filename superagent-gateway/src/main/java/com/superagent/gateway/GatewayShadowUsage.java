package com.superagent.gateway;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.gateway.RunAttribution;
import com.superagent.core.usage.TokenUsage;
import com.superagent.core.usage.UsageContext;
import com.superagent.core.usage.UsageRecorder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * Gateway metering: what the gateway saw on the wire for one managed run, kept as a {@link UsageContext#SOURCE_GATEWAY}
 * usage row carrying the run id and its attribution (task, agent, session, message, step), with cache read / write
 * split out so it prices like the CLI's own row. Reports read these rows in GATEWAY_PRIMARY and the CLI's TOKENS in
 * LEGACY / SHADOW; either way recording never fails the model call.
 */
@Component
public class GatewayShadowUsage {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final ObjectProvider<UsageRecorder> recorder;

    @Autowired
    public GatewayShadowUsage(ObjectProvider<UsageRecorder> recorder) {
        this.recorder = recorder;
    }

    /**
     * Must run inside the grant's tenant (the proxy does). Tokens are the vendor's final usage for one call:
     * {@code inputTokens} uncached input, {@code cacheRead} / {@code cacheWrite} as the vendor reported them.
     */
    public void record(ModelRunGrant grant, long inputTokens, long outputTokens, long cacheRead, long cacheWrite,
                       String requestModel) {
        UsageRecorder usage = recorder == null ? null : recorder.getIfAvailable();
        if (usage == null || grant == null || inputTokens + outputTokens + cacheRead + cacheWrite <= 0) {
            return;
        }
        String model = grant.model() != null && !grant.model().isBlank() ? grant.model()
                : requestModel != null && !requestModel.isBlank() ? requestModel : grant.cli();
        TokenUsage tokens = new TokenUsage(model, Math.max(0, inputTokens), Math.max(0, cacheRead),
                Math.max(0, cacheWrite), 0, Math.max(0, outputTokens), 0, null);
        RunAttribution a = grant.attribution() == null ? RunAttribution.NONE : grant.attribution();
        usage.record(new UsageContext(grant.payerUserId(), UsageContext.SOURCE_GATEWAY, a.agentId(), a.taskId(),
                        a.sessionId(), grant.cli() == null ? null : grant.cli().toLowerCase(Locale.ROOT),
                        a.messageId(), a.step(), grant.runId()),
                json(tokens));
    }

    private static String json(TokenUsage tokens) {
        try {
            return JSON.writeValueAsString(java.util.List.of(tokens));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
