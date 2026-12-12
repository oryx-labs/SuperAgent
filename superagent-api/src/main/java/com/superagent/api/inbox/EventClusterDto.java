package com.superagent.api.inbox;

import java.time.Instant;

/** One thing being worked on, as the owner sees it: what it is about, where it stands, and what it is made of. */
public record EventClusterDto(String id, String title, String summary, String scope, String projectId, String state,
                              String lastMessageId, Instant lastActivityAt, Instant createdAt, int messageCount) {}
