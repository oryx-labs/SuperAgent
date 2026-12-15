package com.superagent.api.inbox;

import java.time.Instant;

/** One attempt to tell the owner something through a channel: what went out, and how far it got. */
public record NotificationDto(String id, String channel, String body, String status, String error,
                              Instant createdAt, Instant sentAt) {}
