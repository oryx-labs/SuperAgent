package com.superagent.core.org;

import java.util.List;
import java.util.Optional;

/**
 * People the directory knows and no account exists for, waiting for an administrator to activate them. Every read
 * and write is within the current company ({@link com.superagent.core.tenant.TenantContext}).
 */
public interface PendingMemberStore {

    List<PendingMember> list();

    Optional<PendingMember> find(String id);

    Optional<PendingMember> findByExternalId(String provider, String externalId);

    /** Inserts the row, or replaces the one with the same id. */
    PendingMember save(PendingMember member);

    void delete(String id);

    /** Drops what another suite left behind: every row whose provider is not {@code provider}. */
    void deleteExceptProvider(String provider);
}
