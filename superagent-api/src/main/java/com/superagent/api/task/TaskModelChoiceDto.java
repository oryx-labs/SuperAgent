package com.superagent.api.task;

import java.time.Instant;

/**
 * One decision about which model ran a task, for its "model choice" tab. {@code by}: judge | user | fallback |
 * escalation; {@code purpose}: task | spec | check | fix | review (what the model is for); {@code candidates}: the
 * models it could have run on, one per line ("id | tier | $in / $out | …").
 */
public record TaskModelChoiceDto(int seq, String by, String difficulty, String tier, String model, String cli,
                                 String judge, String candidates, String reasoning, String rulesVersion,
                                 Instant createdAt, String purpose) {
}
