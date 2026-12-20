package com.superagent.core.permission;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** The directories the current company syncs external groups from. */
public interface PermissionGroupSourceStore {

    List<PermissionGroupSource> list();

    Optional<PermissionGroupSource> find(String id);

    PermissionGroupSource save(PermissionGroupSource source);

    void delete(String id);

    /** Records how the last sync went and when it ran. */
    void markSync(String id, Instant at, String status, String error);
}
