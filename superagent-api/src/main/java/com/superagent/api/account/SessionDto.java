package com.superagent.api.account;

import java.time.Instant;

/** One signed-in device: what it is, when it signed in, and whether it is the request asking. */
public record SessionDto(String id, String device, String ip, Instant loginAt, Instant lastSeen, boolean current) {
}
