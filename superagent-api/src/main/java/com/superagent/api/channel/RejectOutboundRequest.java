package com.superagent.api.channel;

/** Turning a proposed proactive message down, with the reason kept on the record. */
public record RejectOutboundRequest(String reason) {
}
