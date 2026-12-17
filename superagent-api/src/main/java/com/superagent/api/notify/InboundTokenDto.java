package com.superagent.api.notify;

import java.time.Instant;

/** One push address for inbound alerts, as the settings page sees it (never the token itself). */
public record InboundTokenDto(String id, String name, boolean disabled, String createdBy, Instant createdAt,
                              Instant lastUsedAt) {
}
