package com.superagent.core.notify;

import java.util.List;
import java.util.Optional;

/**
 * Push addresses for inbound alerts, one per company. Platform data: a sender has no session, so the store resolves
 * the company from the token. Tenant-facing calls pass the company explicitly and are checked by the service.
 */
public interface InboundTokenStore {

    void create(InboundToken token);

    Optional<InboundToken> find(String id);

    /** The token with this hash, whatever company it belongs to: that is how the company is found. */
    Optional<InboundToken> byHash(String hash);

    List<InboundToken> byCompany(String companyId);

    /** Name, state and last use; the hash and company never change. */
    void update(InboundToken token);

    void delete(String id);
}
