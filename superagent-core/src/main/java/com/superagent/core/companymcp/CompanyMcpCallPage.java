package com.superagent.core.companymcp;

import java.util.List;

/** A page of a company's MCP call log, newest first, with the number of rows the query matches. */
public record CompanyMcpCallPage(
        List<CompanyMcpCall> items,
        long total,
        int page,
        int size) {
}
