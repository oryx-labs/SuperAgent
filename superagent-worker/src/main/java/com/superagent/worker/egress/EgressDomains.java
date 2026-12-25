package com.superagent.worker.egress;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Per security domain egress (company + delegate + authorization scope): each domain the Worker's operator lists in
 * {@code SUPERAGENT_EGRESS_DOMAINS} gets its own proxy, on its own listener and with its own {@link EgressPolicy}, so
 * a run of that domain can reach only what its domain allows. The run is pointed at its domain's proxy and reaches
 * it over that domain's own bridge socket, so it can neither see nor use another domain's socket or policy.
 *
 * <p>Format of the variable: {@code domain=host1,host2;domain2=host3} (a domain with no hosts gets the built-in
 * hosts only). A run whose domain is not listed uses the Worker's default egress.
 */
public final class EgressDomains implements AutoCloseable {

    private final Map<String, EgressProxy> proxies = new LinkedHashMap<>();

    private EgressDomains() {
    }

    /** Parses {@code raw} into domain → policy; {@code personal} makes every domain open (as the default is). */
    public static Map<String, EgressPolicy> parse(String raw, String controlUrl, boolean personal) {
        Map<String, EgressPolicy> out = new LinkedHashMap<>();
        if (raw == null || raw.isBlank()) {
            return out;
        }
        for (String part : raw.split(";")) {
            if (part.isBlank()) {
                continue;
            }
            int eq = part.indexOf('=');
            String domain = (eq < 0 ? part : part.substring(0, eq)).strip();
            String hosts = eq < 0 ? "" : part.substring(eq + 1).strip();
            if (domain.isEmpty() || !domain.matches("[A-Za-z0-9._:/-]{1,200}")) {
                continue;
            }
            out.put(domain, personal ? EgressPolicy.of("*", null) : EgressPolicy.of(hosts, controlUrl));
        }
        return out;
    }

    /** Starts one proxy per domain; returns the proxies by domain. */
    public static EgressDomains start(Map<String, EgressPolicy> policies, EgressProxy.Refused refused) throws IOException {
        EgressDomains domains = new EgressDomains();
        for (Map.Entry<String, EgressPolicy> e : policies.entrySet()) {
            domains.proxies.put(e.getKey(), EgressProxy.start(e.getValue(), refused));
        }
        return domains;
    }

    public Map<String, EgressProxy> proxies() {
        return java.util.Collections.unmodifiableMap(proxies);
    }

    @Override
    public void close() {
        for (EgressProxy p : proxies.values()) {
            try {
                p.close();
            } catch (IOException | RuntimeException e) {
                // closing the rest still matters
            }
        }
    }
}
