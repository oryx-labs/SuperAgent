package com.superagent.core.gateway;

import com.superagent.core.process.LaunchSpec;

import java.util.Optional;

/**
 * The control plane's side of the model gateway in the Worker (12-06): a run gets a run token in place of the key and
 * calls its Worker's gateway with it; the Worker asks here for the company's key, one call at a time, and reports what
 * the call used. A token is only good on the Worker its run was sent to.
 */
public interface WorkerGateway {

    /** A run leaving for {@code worker}: the run tokens in it are good there, and nowhere else. */
    void sentTo(String worker, LaunchSpec spec);

    /**
     * The key for one model call {@code worker} took with {@code token}. {@code callId} names the call (the same on
     * every ask for it; null from a Worker that doesn't send one). {@code failed} and {@code reason}: the key that call
     * just failed on, asking for the next; empty when there's no other one. Throws {@link BadToken} for a token that
     * isn't good there, a {@link com.superagent.core.error.ForbiddenException} when the company has no key, a
     * {@link RateLimited} when the person or company is over its gateway limits.
     */
    Optional<Key> key(String worker, String token, String callId, String failed, String reason);

    /** The call named {@code callId} is over (whatever its outcome): its concurrency slot goes. Nothing to answer. */
    default void callEnded(String worker, String token, String callId) {
    }

    /**
     * What one finished call {@code worker} took with {@code token} used, as the vendor reported it:
     * {@code input} uncached, {@code cacheRead} / {@code cacheWrite} split out.
     */
    void used(String worker, String token, String model, long input, long output, long cacheRead, long cacheWrite);

    /** One key for one call: {@code id} names it (to ask past it), {@code baseUrl} the vendor's address. */
    record Key(String id, String cli, String protocol, String model, String baseUrl, String apiKey, boolean bearer,
               /** The models this run may call; null or empty: {@code model} only. */
               java.util.Set<String> allowedModels) {

        public Key(String id, String cli, String protocol, String model, String baseUrl, String apiKey, boolean bearer) {
            this(id, cli, protocol, model, baseUrl, apiKey, bearer, null);
        }

        @Override
        public String toString() { // never print the key
            return "Key[" + id + " " + cli + " " + baseUrl + "]";
        }
    }

    /** No such run token, it ended, or it wasn't sent to the Worker asking. */
    final class BadToken extends RuntimeException {
        public BadToken(String message) {
            super(message);
        }
    }

    /** Over the person's or the company's gateway limits: the CLI is answered 429, told how long to wait. */
    final class RateLimited extends RuntimeException {
        private final int retryAfterSeconds;

        public RateLimited(int retryAfterSeconds, String message) {
            super(message);
            this.retryAfterSeconds = Math.max(0, retryAfterSeconds);
        }

        public int retryAfterSeconds() {
            return retryAfterSeconds;
        }
    }
}
