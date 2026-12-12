package com.superagent.core.mfa;

import java.time.Instant;
import java.util.List;

/**
 * One person's second factor. The TOTP secret is stored encrypted; recovery codes are stored only as hashes and each
 * one stops working after it is used. {@code lastCounter} is the last TOTP step accepted, so the same six digits can't
 * be replayed inside their window. {@code enabled} false means an enrollment was started but never confirmed.
 */
public record MfaSetting(String userId, String secretCipher, boolean enabled, List<String> recoveryHashes,
                         Instant createdAt, Instant confirmedAt, Long lastCounter) {

    public MfaSetting(String userId, String secretCipher, boolean enabled, List<String> recoveryHashes,
                      Instant createdAt, Instant confirmedAt) {
        this(userId, secretCipher, enabled, recoveryHashes, createdAt, confirmedAt, null);
    }

    public MfaSetting confirmed(Instant when, List<String> hashes, long counter) {
        return new MfaSetting(userId, secretCipher, true, hashes, createdAt, when, counter);
    }

    public MfaSetting withRecoveryHashes(List<String> hashes) {
        return new MfaSetting(userId, secretCipher, enabled, hashes, createdAt, confirmedAt, lastCounter);
    }

    /** Remembers the step just accepted, so it (and anything older) is refused next time. */
    public MfaSetting accepted(long counter) {
        return new MfaSetting(userId, secretCipher, enabled, recoveryHashes, createdAt, confirmedAt, counter);
    }
}
