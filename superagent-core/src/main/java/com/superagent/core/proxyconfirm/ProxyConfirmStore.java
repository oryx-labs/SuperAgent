package com.superagent.core.proxyconfirm;

import java.util.List;
import java.util.Optional;

/** Persistence SPI for proxy-confirm rules and records; every call is for the current company. */
public interface ProxyConfirmStore {

    Optional<ProxyConfirmRule> findRule(String owner, String projectId);

    /** Every rule the owner has (global and per project): the one-click stop turns them all off. */
    List<ProxyConfirmRule> rules(String owner);

    void saveRule(ProxyConfirmRule rule);

    void deleteRule(String owner, String projectId);

    void saveRecord(ProxyConfirmRecord record);

    Optional<ProxyConfirmRecord> findRecord(String id);

    /** Newest first; {@code owner} null = everyone in the company. */
    List<ProxyConfirmRecord> records(String owner, int limit);
}
