package com.superagent.core.mfa;

import java.util.Optional;

/** The current company's second factors, one row per user. */
public interface MfaStore {

    Optional<MfaSetting> find(String userId);

    MfaSetting save(MfaSetting setting);

    void delete(String userId);
}
