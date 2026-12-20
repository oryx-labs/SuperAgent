package com.superagent.core.permission;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** The result of one authorization check. */
public record Decision(boolean allowed, String reason, String source, String ruleId, List<Obligation> obligations,
                       Instant decidedAt, Duration ttl) {

    public static final String SOURCE_HARD = "hard";
    public static final String SOURCE_BUILTIN = "builtin";
    public static final String SOURCE_EXTERNAL = "external";

    public Decision {
        obligations = obligations == null ? List.of() : List.copyOf(obligations);
        decidedAt = decidedAt == null ? Instant.now() : decidedAt;
        ttl = ttl == null ? Duration.ZERO : ttl;
    }

    public static Decision allow(String source, String reason, String ruleId) {
        return new Decision(true, reason, source, ruleId, List.of(), Instant.now(), Duration.ZERO);
    }

    public static Decision deny(String source, String reason, String ruleId) {
        return new Decision(false, reason, source, ruleId, List.of(), Instant.now(), Duration.ZERO);
    }

    public Decision withObligations(List<Obligation> extra) {
        if (extra == null || extra.isEmpty()) {
            return this;
        }
        List<Obligation> merged = new ArrayList<>(obligations);
        merged.addAll(extra);
        return new Decision(allowed, reason, source, ruleId, merged, decidedAt, ttl);
    }

    public Decision withTtl(Duration newTtl) {
        return new Decision(allowed, reason, source, ruleId, obligations, decidedAt, newTtl);
    }
}
