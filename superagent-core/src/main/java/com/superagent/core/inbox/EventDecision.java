package com.superagent.core.inbox;

import java.time.Instant;
import java.util.UUID;

/** One judgement the pipeline made about a cluster: which stage, what it decided, on what grounds. */
public record EventDecision(
        String id,
        String clusterId,
        /** filter | triage | aggregate | decide | act | confirm */
        String stage,
        /** ignore | record | notify | todo | requirement | task | propose */
        String action,
        double confidence,
        String reason,
        /** rule | model | human */
        String by,
        Instant createdAt) {

    public static final String TRIAGE = "triage";
    /** A message joined a cluster about the same thing, from another conversation. */
    public static final String AGGREGATE = "aggregate";
    public static final String MERGE = "merge";
    public static final String IGNORE = "ignore";
    public static final String RECORD = "record";
    public static final String NOTIFY = "notify";
    public static final String TODO = "todo";
    public static final String REQUIREMENT = "requirement";
    public static final String TASK = "task";
    public static final String PROPOSE = "propose";
    public static final String BY_RULE = "rule";
    public static final String BY_MODEL = "model";
    public static final String BY_HUMAN = "human";

    public static EventDecision of(String clusterId, String stage, String action, double confidence, String reason,
                                   String by, Instant at) {
        return new EventDecision(UUID.randomUUID().toString(), clusterId, stage, action, confidence, reason, by, at);
    }
}
