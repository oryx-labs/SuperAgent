package com.superagent.core.companymcp;

import java.util.List;
import java.util.Optional;

/** The current company's built-in MCP systems. */
public interface CompanyMcpSystemStore {

    List<CompanyMcpSystem> list();

    Optional<CompanyMcpSystem> find(String id);

    CompanyMcpSystem save(CompanyMcpSystem system);

    void delete(String id);
}
