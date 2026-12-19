package com.superagent.core.gateway;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Internal gateway keys of the current company ({@code gateway_user_key}); hashes only. */
public interface GatewayUserKeyStore {

    GatewayUserKey save(GatewayUserKey key);

    Optional<GatewayUserKey> find(String id);

    /** The one key the person holds now, if any. */
    Optional<GatewayUserKey> findActive(String userId);

    Optional<GatewayUserKey> findByHash(String keyHash);

    /** Every key of the company, newest first (active, rotated and revoked). */
    List<GatewayUserKey> listAll();

    List<GatewayUserKey> listByUser(String userId);

    void touch(String id, Instant usedAt);
}
