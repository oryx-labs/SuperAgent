package com.superagent.core.audit;

import java.time.Instant;
import java.util.List;

/**
 * What to list from a company's audit: any of {@code actions}, {@code actor}, and a time window, all optional.
 * Paging is 1-based; {@code size} is capped by the caller.
 */
public record AuditQuery(
        List<String> actions,
        String actor,
        Instant from,
        Instant to,
        int page,
        int size) {
}
