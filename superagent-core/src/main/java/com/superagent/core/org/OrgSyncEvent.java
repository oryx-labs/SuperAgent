package com.superagent.core.org;

import java.time.Instant;

/**
 * One change notification an office suite pushed to the company's callback URL. Events only wake the sync up; what
 * changed is settled by the sync itself, so an event that arrives twice (or a burst of them) costs one sync.
 */
public record OrgSyncEvent(String provider, String eventId, String eventType, Instant receivedAt) {
}
