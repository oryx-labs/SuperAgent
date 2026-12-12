package com.superagent.core.inbox;

import java.time.Instant;

/** A light wake-up: a message was stored for this recipient. Losing it is harmless — consumers pull. */
public record InboxArrived(String owner, String id, Instant receivedAt) {
}
