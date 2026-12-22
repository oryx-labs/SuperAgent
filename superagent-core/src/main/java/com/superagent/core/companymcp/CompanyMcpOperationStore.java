package com.superagent.core.companymcp;

import java.util.List;
import java.util.Optional;

/** The operations (tools) of the current company's built-in MCP systems. */
public interface CompanyMcpOperationStore {

    List<CompanyMcpOperation> list();

    List<CompanyMcpOperation> ofSystem(String systemId);

    Optional<CompanyMcpOperation> find(String id);

    Optional<CompanyMcpOperation> findByKey(String key);

    CompanyMcpOperation save(CompanyMcpOperation operation);

    void delete(String id);
}
