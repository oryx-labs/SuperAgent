package com.superagent.worker.egress;

import com.superagent.core.net.EgressGuard;
import com.superagent.core.provider.ProviderCatalog;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Where a run may go through the egress proxy. Closed by default: a Worker's runs reach only the model vendors, the
 * package registries, GitHub and the control plane, plus what the Worker's operator lists
 * ({@code SUPERAGENT_EGRESS_ALLOW}: hosts, {@code *.domain} for a domain and its subdomains, an IP address or
 * {@code a.b.c.d/n} range for an internal service, {@code *} for anywhere).
 *
 * <p>The built-in hosts are reached on 80/443 only and must resolve to public addresses. A host the operator names
 * explicitly is trusted on any port; an internal address is reachable only when the operator named the address or its
 * range — a listed host name that resolves to a private address is still refused.
 */
public final class EgressPolicy {

    private static final List<String> DEFAULTS = List.of(
            "*.anthropic.com", "claude.ai", "*.claude.ai", "*.claude.com",
            "*.openai.com", "chatgpt.com", "*.chatgpt.com",
            "*.deepseek.com", "*.bigmodel.cn", "*.z.ai", "*.moonshot.cn", "*.kimi.com", "*.x.ai",
            "registry.npmjs.org", "registry.npmmirror.com", "pypi.org", "files.pythonhosted.org",
            "repo.maven.apache.org", "repo1.maven.org", "maven.aliyun.com",
            "github.com", "*.github.com", "*.githubusercontent.com");
    private static final Set<Integer> DEFAULT_PORTS = Set.of(80, 443);

    private final Set<String> allowed;
    private final Set<String> explicit;
    private final boolean open;

    private EgressPolicy(Set<String> allowed, Set<String> explicit, boolean open) {
        this.allowed = Set.copyOf(allowed);
        this.explicit = Set.copyOf(explicit);
        this.open = open;
    }

    /**
     * The built-in hosts (the vendors' own API hosts and the control plane's host among them) plus {@code extra}
     * (comma or space separated); nothing extra: still only those built-in hosts. {@code *} in {@code extra}: anywhere.
     */
    public static EgressPolicy of(String extra, String controlUrl) {
        Set<String> all = new LinkedHashSet<>(DEFAULTS);
        ProviderCatalog.all().stream().map(ProviderCatalog.Entry::access)
                .filter(a -> a != null && a.defaultBaseUrl() != null)
                .map(a -> host(a.defaultBaseUrl())).filter(h -> h != null).forEach(all::add);
        String control = controlUrl == null ? null : host(controlUrl);
        if (control != null) {
            all.add(control);
        }
        Set<String> named = new LinkedHashSet<>();
        if (control != null) {
            named.add(control);
        }
        boolean open = false;
        if (extra != null) {
            for (String e : extra.split("[,\\s]+")) {
                if (e.isBlank()) {
                    continue;
                }
                String v = e.strip().toLowerCase(Locale.ROOT);
                if ("*".equals(v)) {
                    open = true;
                    continue;
                }
                all.add(v);
                named.add(v);
            }
        }
        return new EgressPolicy(all, named, open);
    }

    /** Whether it lets runs anywhere (only recording where they go): an employee's own computer. */
    public boolean open() {
        return open;
    }

    /** Whether {@code host} is an allowed host name. */
    public boolean allows(String host) {
        if (host == null || host.isBlank()) {
            return false;
        }
        String h = host.strip().toLowerCase(Locale.ROOT);
        if (h.endsWith(".")) {
            h = h.substring(0, h.length() - 1);
        }
        if (open) {
            return true;
        }
        for (String p : allowed) {
            if (p.equals(h) || p.startsWith("*.") && (h.equals(p.substring(2)) || h.endsWith(p.substring(1)))) {
                return true;
            }
        }
        return false;
    }

    /** Whether {@code port} may be reached for {@code host}: 80/443, or any port of a host the operator named. */
    public boolean portAllowed(String host, int port) {
        if (open || DEFAULT_PORTS.contains(port)) {
            return true;
        }
        return namedHost(host);
    }

    /**
     * Whether the proxy may connect to {@code address} for an allowed host: public addresses only, unless the operator
     * named that address or a range covering it.
     */
    public boolean addressAllowed(InetAddress address) {
        if (open || EgressGuard.isPublic(address)) {
            return true;
        }
        return explicit.stream().anyMatch(e -> e.contains("/") && inRange(address, e)
                || e.equals(address.getHostAddress()));
    }

    private boolean namedHost(String host) {
        if (host == null) {
            return false;
        }
        String h = host.strip().toLowerCase(Locale.ROOT);
        if (h.endsWith(".")) {
            h = h.substring(0, h.length() - 1);
        }
        for (String p : explicit) {
            if (!p.contains("/") && (p.equals(h) || p.startsWith("*.") && (h.equals(p.substring(2)) || h.endsWith(p.substring(1))))) {
                return true;
            }
        }
        return false;
    }

    List<String> allowed() {
        return new ArrayList<>(allowed);
    }

    private static boolean inRange(InetAddress address, String cidr) {
        String[] p = cidr.split("/");
        try {
            int bits = Integer.parseInt(p[1]);
            InetAddress net = InetAddress.getByName(p[0]);
            if (!(address instanceof Inet4Address) || !(net instanceof Inet4Address) || bits < 0 || bits > 32) {
                return false;
            }
            int mask = bits == 0 ? 0 : -1 << (32 - bits);
            return (toInt(net.getAddress()) & mask) == (toInt(address.getAddress()) & mask);
        } catch (RuntimeException | UnknownHostException e) {
            return false; // a malformed entry allows nothing
        }
    }

    private static int toInt(byte[] b) {
        return (b[0] & 0xff) << 24 | (b[1] & 0xff) << 16 | (b[2] & 0xff) << 8 | (b[3] & 0xff);
    }

    private static String host(String url) {
        try {
            String h = URI.create(url.strip()).getHost();
            return h == null ? null : h.toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
