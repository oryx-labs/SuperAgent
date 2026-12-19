package com.superagent.cluster;

import java.util.Locale;

/**
 * What one node of a deployment does: {@code router} (the control plane), {@code worker} (execution), or both.
 * Fixed at start; configured in the config file, {@code SUPERAGENT_ROLE}, or {@code --role}.
 */
public record NodeRole(boolean router, boolean worker) {

    public static final NodeRole ROUTER = new NodeRole(true, false);
    public static final NodeRole WORKER = new NodeRole(false, true);
    public static final NodeRole ROUTER_WORKER = new NodeRole(true, true);
    public static final NodeRole DEFAULT = ROUTER_WORKER;

    /** {@code router}, {@code worker}, {@code router+worker}, {@code router,worker} (case-insensitive). */
    public static NodeRole parse(String raw) {
        String s = raw == null ? "" : raw.strip().toLowerCase(Locale.ROOT);
        if (s.isEmpty()) {
            return DEFAULT;
        }
        boolean router = false;
        boolean worker = false;
        for (String part : s.split("[+,]")) {
            switch (part.strip()) {
                case "router" -> router = true;
                case "worker" -> worker = true;
                case "router+worker", "both" -> {
                    router = true;
                    worker = true;
                }
                default -> throw new IllegalArgumentException(
                        "unknown node role '" + part.strip() + "' (expected router, worker or router+worker)");
            }
        }
        if (!router && !worker) {
            throw new IllegalArgumentException("empty node role (expected router, worker or router+worker)");
        }
        return new NodeRole(router, worker);
    }

    /** Canonical, comma separated form, as stored in cluster_node.roles. */
    public String wire() {
        return router && worker ? "router,worker" : router ? "router" : "worker";
    }
}
