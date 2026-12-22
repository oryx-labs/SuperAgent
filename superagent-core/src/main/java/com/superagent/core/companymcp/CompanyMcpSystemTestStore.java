package com.superagent.core.companymcp;

import java.util.List;
import java.util.Optional;

/** The latest connectivity test per company MCP system; a new one replaces the old. */
public interface CompanyMcpSystemTestStore {

    void save(CompanyMcpSystemTest test);

    Optional<CompanyMcpSystemTest> find(String systemId);

    List<CompanyMcpSystemTest> list();

    void delete(String systemId);
}
