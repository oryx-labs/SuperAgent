package com.superagent.core.companymcp;

import java.util.List;

/** The call log of the current company's built-in MCP tools; newest first. */
public interface CompanyMcpCallStore {

    void append(CompanyMcpCall call);

    /** Newest first, narrowed by any non-null filter. */
    List<CompanyMcpCall> list(String systemId, String tool, String userId, String status, int limit);

    /**
     * One page of calls matching any non-null filter, newest first. Stores that can count and page in the database
     * override this; the default narrows {@link #list} in memory.
     */
    default CompanyMcpCallPage query(CompanyMcpCallQuery q) {
        List<CompanyMcpCall> all = list(q.systemId(), q.tool(), q.userId(), q.status(), 500).stream()
                .filter(c -> q.from() == null || c.createdAt() == null || !c.createdAt().isBefore(q.from()))
                .filter(c -> q.to() == null || c.createdAt() == null || c.createdAt().isBefore(q.to()))
                .toList();
        int size = Math.max(1, Math.min(q.size(), 200));
        int page = Math.max(1, q.page());
        int start = Math.min(all.size(), (page - 1) * size);
        int end = Math.min(all.size(), start + size);
        return new CompanyMcpCallPage(all.subList(start, end), all.size(), page, size);
    }

    /** Drops calls older than {@code cutoff}; returns how many went (retention). */
    default int deleteBefore(java.time.Instant cutoff) {
        return 0;
    }
}
