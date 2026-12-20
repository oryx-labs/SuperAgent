package com.superagent.core.permission;

import java.util.Optional;

/** The current company's permission source configuration (at most one row per company). */
public interface PermissionProviderStore {

    Optional<PermissionProviderConfig> find();

    /** Inserts or replaces the company's configuration. */
    PermissionProviderConfig save(PermissionProviderConfig config);
}
