package com.superagent.api.audit;

import java.util.List;

/** A page of the company's audit: newest first, with what paging needs. */
public record AuditPageDto(
        List<AuditEventDto> items,
        long total,
        int page,
        int size) {
}
