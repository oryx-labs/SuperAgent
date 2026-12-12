package com.superagent.api.inbox;

import java.time.Instant;

/** One judgement made about a cluster: stage, action, how sure, on what grounds, and who made it. */
public record EventDecisionDto(String id, String clusterId, String stage, String action, double confidence,
                               String reason, String by, Instant createdAt) {}
