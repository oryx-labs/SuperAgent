package com.superagent.core.worker;

import java.time.Instant;

/**
 * An employee's long-lived token for connecting their own computers as personal Workers (v0.4 §7). It works for more
 * than one computer and until its owner deletes it; only its hash is kept.
 */
public record PersonalWorkerToken(String id, String companyId, String userId, String name, String tokenHash,
                                  Instant createdAt, Instant lastUsedAt) {
}
