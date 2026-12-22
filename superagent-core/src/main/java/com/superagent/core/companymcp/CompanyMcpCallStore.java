package com.superagent.core.companymcp;

import java.util.List;

/** The call log of the current company's built-in MCP tools; newest first. */
public interface CompanyMcpCallStore {

    void append(CompanyMcpCall call);

    /** Newest first, narrowed by any non-null filter. */
    List<CompanyMcpCall> list(String systemId, String tool, String userId, String status, int limit);
}
