package com.superagent.core.token;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Tokens of the current company; the hash is what a request presents and what this store finds. */
public interface ApiTokenStore {

    ApiToken save(ApiToken token);

    Optional<ApiToken> find(String id);

    Optional<ApiToken> findByHash(String tokenHash);

    List<ApiToken> listByUser(String userId);

    /** Records that the token was used, without touching anything else. */
    void touch(String id, Instant usedAt);

    void delete(String id);
}
