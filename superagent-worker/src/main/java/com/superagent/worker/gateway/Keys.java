package com.superagent.worker.gateway;

import java.io.IOException;
import java.util.Optional;

/** Where a Worker's gateway gets the company's key for each model call, and tells what the call used: the control plane. */
public interface Keys {

    /**
     * The key for one call with run token {@code token}; {@code callId} names the call (the same on every ask for
     * it). {@code failed} and {@code reason}: the key it just failed on, asking for the next; empty when there's none.
     * Throws {@link Refused} when the call isn't allowed.
     */
    Optional<Key> key(String token, String callId, Key failed, String reason) throws IOException;

    /** The call named {@code callId} is over (whatever its outcome): its concurrency slot goes back. */
    default void callEnded(String token, String callId) {
    }

    /** One finished call's vendor-reported usage: {@code input} uncached, cache read / write split out. */
    void used(String token, String model, long input, long output, long cacheRead, long cacheWrite);

    /** One key, for one call, in memory only. */
    record Key(String id, String cli, String protocol, String model, String baseUrl, String apiKey, boolean bearer,
               java.util.Set<String> allowedModels) {

        public Key(String id, String cli, String protocol, String model, String baseUrl, String apiKey, boolean bearer) {
            this(id, cli, protocol, model, baseUrl, apiKey, bearer,
                    model == null || model.isBlank() ? java.util.Set.of() : java.util.Set.of(model));
        }

        @Override
        public String toString() { // never print the key
            return "Key[" + id + " " + cli + "]";
        }
    }

    /** Not allowed: {@code status} what the CLI is answered (401 a token that isn't good, 403 otherwise, 429 over limits). */
    final class Refused extends RuntimeException {
        private final int status;
        private final int retryAfterSeconds;

        public Refused(int status, String message) {
            this(status, message, 0);
        }

        public Refused(int status, String message, int retryAfterSeconds) {
            super(message);
            this.status = status;
            this.retryAfterSeconds = Math.max(0, retryAfterSeconds);
        }

        public int status() {
            return status;
        }

        public int retryAfterSeconds() {
            return retryAfterSeconds;
        }
    }
}
