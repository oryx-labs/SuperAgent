package com.superagent.worker.egress;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.URLDecoder;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;

/**
 * The way out of a run (12-06 §6.3): an HTTP proxy on this Worker's loopback that lets a run reach only the hosts its
 * {@link EgressPolicy} allows. HTTPS goes through as a tunnel ({@code CONNECT}); plain HTTP is forwarded one request
 * per connection. Under Docker it is a run's only way out (its container has no network); under bubblewrap the run is
 * pointed at it but could go around it.
 */
public final class EgressProxy implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(EgressProxy.class);
    private static final int MAX_HEAD = 64 * 1024;
    private static final int CONNECT_TIMEOUT_MILLIS = 10_000;

    /** Called when the proxy refuses a host: the run it was for (null when the request didn't say), and the host. */
    public interface Refused {
        void refused(String run, String host);
    }

    private final ServerSocket server;
    private final EgressPolicy policy;
    private final Refused refused;

    private EgressProxy(ServerSocket server, EgressPolicy policy, Refused refused) {
        this.server = server;
        this.policy = policy;
        this.refused = refused == null ? (run, host) -> { } : refused;
    }

    public static EgressProxy start(EgressPolicy policy) throws IOException {
        return start(policy, null);
    }

    public static EgressProxy start(EgressPolicy policy, Refused refused) throws IOException {
        ServerSocket s = new ServerSocket(0, 128, InetAddress.getLoopbackAddress());
        EgressProxy proxy = new EgressProxy(s, policy, refused);
        Thread.ofVirtual().name("egress-proxy").start(proxy::accept);
        log.info("egress proxy on {} ({})", proxy.address(), policy.open() ? "open: SUPERAGENT_EGRESS_ALLOW=*"
                : "only the vendors, registries, GitHub and the control plane, and the hosts SUPERAGENT_EGRESS_ALLOW lists");
        return proxy;
    }

    public int port() {
        return server.getLocalPort();
    }

    public String address() {
        return "http://127.0.0.1:" + port();
    }

    private void accept() {
        while (!server.isClosed()) {
            try {
                Socket client = server.accept();
                Thread.ofVirtual().name("egress").start(() -> serve(client));
            } catch (IOException e) {
                if (!server.isClosed()) {
                    log.warn("egress proxy: {}", e.toString());
                }
            }
        }
    }

    private void serve(Socket client) {
        try (client) {
            InputStream in = client.getInputStream();
            List<String> head = head(in);
            if (head.isEmpty()) {
                return;
            }
            String[] line = head.get(0).split(" ");
            if (line.length != 3) {
                refuse(client, 400, "not an HTTP proxy request");
                return;
            }
            String run = runOf(head);
            if (line[0].equalsIgnoreCase("CONNECT")) {
                tunnel(client, in, line[1], run);
            } else {
                forward(client, in, line, head.subList(1, head.size()), run);
            }
        } catch (IOException e) {
            log.debug("egress connection ended: {}", e.toString());
        }
    }

    private void tunnel(Socket client, InputStream in, String target, String run) throws IOException {
        int colon = target.lastIndexOf(':');
        String host = colon < 0 ? target : target.substring(0, colon);
        int port;
        try {
            port = colon < 0 ? 443 : Integer.parseInt(target.substring(colon + 1));
        } catch (NumberFormatException e) {
            refuse(client, 400, "not a host:port: " + target);
            return;
        }
        Socket upstream = connect(client, host, port, run);
        if (upstream == null) {
            return;
        }
        try (upstream) {
            client.getOutputStream().write("HTTP/1.1 200 Connection Established\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
            client.getOutputStream().flush();
            pipe(client, in, upstream, false);
        }
    }

    /** Plain HTTP: the request line made origin-form, the proxy's own headers dropped, one request per connection. */
    private void forward(Socket client, InputStream in, String[] line, List<String> headers, String run) throws IOException {
        URI uri;
        try {
            uri = URI.create(line[1]);
        } catch (IllegalArgumentException e) {
            refuse(client, 400, "not a URL: " + line[1]);
            return;
        }
        if (!"http".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null) {
            refuse(client, 400, "only http:// URLs are forwarded; use CONNECT for https");
            return;
        }
        int port = uri.getPort() < 0 ? 80 : uri.getPort();
        Socket upstream = connect(client, uri.getHost(), port, run);
        if (upstream == null) {
            return;
        }
        String path = (uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath())
                + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
        StringBuilder out = new StringBuilder(line[0]).append(' ').append(path).append(' ').append(line[2]).append("\r\n");
        for (String h : headers) {
            String name = h.substring(0, Math.max(0, h.indexOf(':'))).strip().toLowerCase(Locale.ROOT);
            if (!name.startsWith("proxy-") && !name.equals("connection") && !name.equals("keep-alive")) {
                out.append(h).append("\r\n");
            }
        }
        out.append("Connection: close\r\n\r\n");
        try (upstream) {
            upstream.getOutputStream().write(out.toString().getBytes(StandardCharsets.ISO_8859_1));
            pipe(client, in, upstream, true);
        }
    }

    /**
     * A connection to {@code host:port} once it is allowed: the host is on the list, the port is allowed, and every
     * address the host resolves to passes the address check (public, or named by the operator). The connection goes
     * to the checked address itself, never to a second lookup that could answer differently. Null when refused; the
     * client has then been told why.
     */
    private Socket connect(Socket client, String host, int port, String run) throws IOException {
        if (host == null || host.isBlank() || !policy.allows(host)) {
            deny(client, run, host, "a run on this Worker may not reach " + host
                    + " (add it to the Worker's SUPERAGENT_EGRESS_ALLOW)");
            return null;
        }
        if (!policy.portAllowed(host, port)) {
            deny(client, run, host, "a run on this Worker may not reach " + host + " on port " + port
                    + " (only 80 and 443, or a host named in SUPERAGENT_EGRESS_ALLOW)");
            return null;
        }
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        } catch (UnknownHostException e) {
            refuse(client, 502, "can't resolve " + host);
            return null;
        }
        InetAddress target = null;
        for (InetAddress a : addresses) {
            if (!policy.addressAllowed(a)) {
                deny(client, run, host, host + " resolves to an internal address (" + a.getHostAddress()
                        + "): refused before connecting");
                return null;
            }
            if (target == null) {
                target = a;
            }
        }
        if (target == null) {
            refuse(client, 502, "can't resolve " + host);
            return null;
        }
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress(target, port), CONNECT_TIMEOUT_MILLIS);
            log.debug("egress to {} ({}:{})", host, target.getHostAddress(), port);
            return s;
        } catch (IOException e) {
            closeQuietly(s);
            refuse(client, 502, "can't reach " + host + ": " + e.getMessage());
            return null;
        }
    }

    private void deny(Socket client, String run, String host, String message) throws IOException {
        log.info("egress to {} refused: {}{}", host, message, run == null ? "" : " (run " + run + ")");
        try {
            refused.refused(run, host);
        } catch (RuntimeException e) {
            log.debug("egress refusal not reported: {}", e.toString());
        }
        refuse(client, 403, "SuperAgent: " + message);
    }

    /**
     * The run named by the proxy credentials in {@code head} ({@code Proxy-Authorization: Basic base64(run:…)}), or
     * null when the request carries none; the proxy never requires them.
     */
    static String runOf(List<String> head) {
        for (String h : head) {
            int colon = h.indexOf(':');
            if (colon <= 0 || !h.substring(0, colon).trim().equalsIgnoreCase("Proxy-Authorization")) {
                continue;
            }
            String value = h.substring(colon + 1).trim();
            if (!value.regionMatches(true, 0, "Basic ", 0, 6)) {
                continue;
            }
            try {
                String decoded = new String(Base64.getDecoder().decode(value.substring(6).trim()), StandardCharsets.UTF_8);
                String user = decoded.contains(":") ? decoded.substring(0, decoded.indexOf(':')) : decoded;
                user = URLDecoder.decode(user, StandardCharsets.UTF_8);
                if (user.matches("[A-Za-z0-9._-]{1,128}")) {
                    return user;
                }
            } catch (IllegalArgumentException ignored) {
                // not base64 / not a run id: reported without a run
            }
        }
        return null;
    }

    /**
     * Both ways until both ends are done; one side finishing half-closes the other. {@code oneRequest}: plain HTTP is
     * one request per connection, so once its answer is through the client's connection is closed outright. Left
     * half-open, a client that pools connections would send its next request into one nobody reads, and wait forever.
     */
    private static void pipe(Socket client, InputStream fromClient, Socket upstream, boolean oneRequest) throws IOException {
        Thread up = Thread.ofVirtual().start(() -> {
            try {
                fromClient.transferTo(upstream.getOutputStream());
                upstream.shutdownOutput();
            } catch (IOException e) {
                closeQuietly(upstream);
            }
        });
        try {
            upstream.getInputStream().transferTo(client.getOutputStream());
            if (oneRequest) {
                closeQuietly(client);
                closeQuietly(upstream);
            } else {
                client.shutdownOutput();
            }
        } catch (IOException e) {
            closeQuietly(upstream);
        }
        try {
            up.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** The request head's lines, read up to the blank line (not past it: what follows is the body or the tunnel). */
    private static List<String> head(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int b, size = 0;
        while ((b = in.read()) >= 0) {
            buf.write(b);
            if (++size > MAX_HEAD) {
                throw new IOException("request head too large");
            }
            byte[] a = buf.toByteArray();
            int n = a.length;
            if (n >= 4 && a[n - 4] == '\r' && a[n - 3] == '\n' && a[n - 2] == '\r' && a[n - 1] == '\n') {
                break;
            }
        }
        List<String> lines = new ArrayList<>();
        for (String l : buf.toString(StandardCharsets.ISO_8859_1).split("\r\n")) {
            if (!l.isEmpty()) {
                lines.add(l);
            }
        }
        return lines;
    }

    private static void refuse(Socket client, int status, String message) throws IOException {
        byte[] body = (message + "\n").getBytes(StandardCharsets.UTF_8);
        String reason = switch (status) {
            case 400 -> "Bad Request";
            case 403 -> "Forbidden";
            default -> "Bad Gateway";
        };
        OutputStream out = client.getOutputStream();
        out.write(("HTTP/1.1 " + status + " " + reason + "\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: "
                + body.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
        out.write(body);
        out.flush();
    }

    private static void closeQuietly(Socket s) {
        try {
            s.close();
        } catch (IOException ignored) {
            // already gone
        }
    }

    @Override
    public void close() throws IOException {
        server.close();
    }
}
