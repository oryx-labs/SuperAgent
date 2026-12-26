package com.superagent.core.apitoken;

import java.util.List;
import java.util.Optional;

/**
 * Storage of open API tokens. Platform data (no tenant policy): authentication looks a token up by hash, which
 * names its company, so callers need no tenant context for that path.
 */
public interface ApiTokenStore {

    Optional<ApiToken> findById(String id);

    Optional<ApiToken> findByHash(String tokenHash);

    List<ApiToken> listByCompany(String companyId);

    void create(ApiToken token);

    void update(ApiToken token);
}
