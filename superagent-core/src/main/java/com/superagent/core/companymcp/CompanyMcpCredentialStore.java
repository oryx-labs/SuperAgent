package com.superagent.core.companymcp;

import java.util.List;
import java.util.Optional;

/** Employees' own credentials for company MCP systems; see {@link CompanyMcpCredential}. */
public interface CompanyMcpCredentialStore {

    Optional<CompanyMcpCredential> find(String systemId, String owner);

    /** Every employee's credential for one system (for the "N connected" count; never shown as tokens). */
    List<CompanyMcpCredential> list(String systemId);

    void save(CompanyMcpCredential credential);

    void delete(String systemId, String owner);

    void deleteAll(String systemId);

    /** Removes every credential {@code owner} holds on any system (a departure or a disabled account). */
    void deleteByOwner(String owner);
}
