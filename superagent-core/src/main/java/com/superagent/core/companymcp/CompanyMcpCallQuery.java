package com.superagent.core.companymcp;

import java.time.Instant;

/**
 * What to list from a company's MCP call log: any of the filters and a time window, all optional.
 * Paging is 1-based; {@code size} is capped by the caller.
 */
public record CompanyMcpCallQuery(
        String systemId,
        String tool,
        String userId,
        String status,
        Instant from,
        Instant to,
        int page,
        int size) {
}
