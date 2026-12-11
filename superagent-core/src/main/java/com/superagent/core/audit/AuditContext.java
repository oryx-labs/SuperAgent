package com.superagent.core.audit;

/**
 * Where the current action came from (IP and user agent), set once per HTTP request by the web layer, so audit
 * events written deeper down carry it without every caller passing it along.
 */
public final class AuditContext {

    /** One request's origin; {@code ip} is the client (not the proxy). */
    public record Origin(String ip, String userAgent) {
    }

    private static final ThreadLocal<Origin> CURRENT = new ThreadLocal<>();

    private AuditContext() {
    }

    public static void set(Origin origin) {
        CURRENT.set(origin);
    }

    public static Origin current() {
        return CURRENT.get();
    }

    public static void clear() {
        CURRENT.remove();
    }
}
