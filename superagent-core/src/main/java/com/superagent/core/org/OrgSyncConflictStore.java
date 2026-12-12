package com.superagent.core.org;

import java.util.List;
import java.util.Optional;

/**
 * What a directory sync could not settle, kept per company. A sync records an open conflict once, clears the
 * provider's open ones before re-detecting, and an administrator resolves them; resolved rows stay as history.
 */
public interface OrgSyncConflictStore {

    List<OrgSyncConflict> list();

    Optional<OrgSyncConflict> find(String id);

    Optional<OrgSyncConflict> findOpen(String provider, String type, String externalId);

    /** Inserts the row, or replaces the one with the same id. */
    OrgSyncConflict save(OrgSyncConflict conflict);

    void delete(String id);

    /** Drops the provider's open conflicts (a sync is about to detect them again); resolved history stays. */
    void deleteOpen(String provider);
}
