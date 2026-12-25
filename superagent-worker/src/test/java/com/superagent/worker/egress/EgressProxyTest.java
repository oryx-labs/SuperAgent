package com.superagent.worker.egress;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/** A run's way out: only to the hosts on the Worker's list, HTTPS as a tunnel, plain HTTP forwarded. */
class EgressProxyTest {

    @Test
    void theListHasTheVendorsTheRegistriesTheControlPlaneAndWhatTheOperatorAdds() {
        EgressPolicy p = EgressPolicy.of("git.acme.internal, *.corp.example", "https://superagent.acme.com:8443");
        assertThat(List.of("api.anthropic.com", "api.deepseek.com", "dashscope.aliyuncs.com", "registry.npmjs.org",
                "github.com", "codeload.github.com", "superagent.acme.com", "git.acme.internal", "corp.example",
                "a.b.corp.example", "API.ANTHROPIC.COM.")).allMatch(p::allows);
        assertThat(List.of("evil.example", "evilgithub.com", "github.com.evil.example", "oss.aliyuncs.com", ""))
                .noneMatch(p::allows);
        assertThat(EgressPolicy.of("*", null).allows("anything.example")).isTrue();
        // Nothing listed: closed but for the built-in hosts and the control plane, never "anywhere".
        EgressPolicy closed = EgressPolicy.of(null, "https://superagent.acme.com");
        assertThat(closed.open()).isFalse();
        assertThat(closed.allows("git.acme.internal")).isFalse();
        assertThat(closed.allows("anything.example")).isFalse();
        assertThat(closed.allows("registry.npmjs.org")).isTrue();
        assertThat(closed.allows("superagent.acme.com")).isTrue();
        assertThat(EgressPolicy.of(" ", null).open()).isFalse();
        assertThat(p.open()).isFalse();
    }

    @Test
    void builtInHostsAreDefaultPortsAndPublicAddressesOnly() throws Exception {
        EgressPolicy p = EgressPolicy.of(null, "https://superagent.acme.com");
        assertThat(p.portAllowed("registry.npmjs.org", 443)).isTrue();
        assertThat(p.portAllowed("registry.npmjs.org", 80)).isTrue();
        assertThat(p.portAllowed("registry.npmjs.org", 22)).isFalse();
        assertThat(p.portAllowed("registry.npmjs.org", 8443)).isFalse();
        assertThat(p.addressAllowed(InetAddress.getByName("1.1.1.1"))).isTrue();
        assertThat(p.addressAllowed(InetAddress.getByName("127.0.0.1"))).isFalse();
        assertThat(p.addressAllowed(InetAddress.getByName("10.0.0.5"))).isFalse();
        assertThat(p.addressAllowed(InetAddress.getByName("169.254.169.254"))).isFalse();

        // Named by the operator: any port; internal addresses only when the address or its range is named.
        EgressPolicy named = EgressPolicy.of("git.acme.internal, 10.8.0.0/16, 127.0.0.1", null);
        assertThat(named.allows("git.acme.internal")).isTrue();
        assertThat(named.portAllowed("git.acme.internal", 2222)).isTrue();
        assertThat(named.addressAllowed(InetAddress.getByName("10.8.3.4"))).isTrue();
        assertThat(named.addressAllowed(InetAddress.getByName("10.9.0.1"))).isFalse();
        assertThat(named.addressAllowed(InetAddress.getByName("127.0.0.1"))).isTrue();
        assertThat(named.addressAllowed(InetAddress.getByName("169.254.169.254"))).isFalse();
    }

    @Test
    void aListedNameThatResolvesToAnInternalAddressIsRefusedBeforeConnecting() throws Exception {
        HttpServer upstream = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        upstream.start();
        try (EgressProxy proxy = EgressProxy.start(EgressPolicy.of("localhost", null))) {
            assertThat(viaTunnel(proxy.port(), "localhost:" + upstream.getAddress().getPort(), ""))
                    .startsWith("HTTP/1.1 403").contains("internal");
        } finally {
            upstream.stop(0);
        }
    }

    @Test
    void anAllowedHostIsReachedAndAnyOtherGetsWhyNot() throws Exception {
        List<String> seen = new CopyOnWriteArrayList<>();
        HttpServer upstream = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        upstream.createContext("/", x -> {
            seen.add(x.getRequestURI() + " proxy-auth=" + x.getRequestHeaders().getFirst("Proxy-Authorization"));
            byte[] b = "upstream".getBytes(StandardCharsets.UTF_8);
            x.sendResponseHeaders(200, b.length);
            x.getResponseBody().write(b);
            x.close();
        });
        upstream.start();
        int port = upstream.getAddress().getPort();
        try (EgressProxy proxy = EgressProxy.start(EgressPolicy.of("127.0.0.1", null))) {
            // Plain HTTP: forwarded in origin form, the proxy's own headers left behind.
            HttpClient http = HttpClient.newBuilder().proxy(ProxySelector.of(new InetSocketAddress("127.0.0.1", proxy.port())))
                    .build();
            HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/a?b=1"))
                    .build(), HttpResponse.BodyHandlers.ofString());
            assertThat(r.statusCode()).isEqualTo(200);
            assertThat(r.body()).isEqualTo("upstream");
            assertThat(seen).containsExactly("/a?b=1 proxy-auth=null");

            // CONNECT: a tunnel, whatever goes through it.
            assertThat(viaTunnel(proxy.port(), "127.0.0.1:" + port, "GET /t HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n"))
                    .startsWith("HTTP/1.1 200 Connection Established").contains("upstream");

            // Not on the list: refused, saying how to allow it; nothing reached.
            assertThat(viaTunnel(proxy.port(), "exfil.example:443", ""))
                    .startsWith("HTTP/1.1 403").contains("exfil.example").contains("SUPERAGENT_EGRESS_ALLOW");
            HttpResponse<String> no = http.send(HttpRequest.newBuilder(URI.create("http://exfil.example/x")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(no.statusCode()).isEqualTo(403);
            assertThat(seen).hasSize(2);
        } finally {
            upstream.stop(0);
        }
    }

    @Test
    void aRefusalNamesTheHostAndTheRunFromTheProxyCredentials() throws Exception {
        List<String> refused = new CopyOnWriteArrayList<>();
        try (EgressProxy proxy = EgressProxy.start(EgressPolicy.of("127.0.0.1", null),
                (run, host) -> refused.add(run + "|" + host))) {
            String cred = "Proxy-Authorization: Basic "
                    + Base64.getEncoder().encodeToString("run-42:".getBytes(StandardCharsets.UTF_8)) + "\r\n";
            assertThat(viaTunnel(proxy.port(), "exfil.example:443", "", cred)).startsWith("HTTP/1.1 403");
            // Plain HTTP with credentials in the request head.
            try (Socket s = new Socket(InetAddress.getLoopbackAddress(), proxy.port())) {
                s.setSoTimeout(10_000);
                s.getOutputStream().write(("GET http://other.example/x HTTP/1.1\r\nHost: other.example\r\n" + cred + "\r\n")
                        .getBytes(StandardCharsets.ISO_8859_1));
                s.getOutputStream().flush();
                assertThat(new String(s.getInputStream().readAllBytes(), StandardCharsets.ISO_8859_1))
                        .startsWith("HTTP/1.1 403");
            }
            // Without credentials the refusal still comes, with no run.
            assertThat(viaTunnel(proxy.port(), "third.example:443", "")).startsWith("HTTP/1.1 403");
            assertThat(refused).containsExactly("run-42|exfil.example", "run-42|other.example", "null|third.example");
        }
        assertThat(EgressProxy.runOf(List.of("Proxy-Authorization: Basic "
                + Base64.getEncoder().encodeToString("r-1:pw".getBytes(StandardCharsets.UTF_8))))).isEqualTo("r-1");
        assertThat(EgressProxy.runOf(List.of("Proxy-Authorization: Bearer x"))).isNull();
        assertThat(EgressProxy.runOf(List.of("Host: x"))).isNull();
    }

    private static String viaTunnel(int proxyPort, String target, String then) throws Exception {
        return viaTunnel(proxyPort, target, then, "");
    }

    private static String viaTunnel(int proxyPort, String target, String then, String extraHead) throws Exception {
        try (Socket s = new Socket(InetAddress.getLoopbackAddress(), proxyPort)) {
            s.setSoTimeout(10_000);
            OutputStream out = s.getOutputStream();
            out.write(("CONNECT " + target + " HTTP/1.1\r\nHost: " + target + "\r\n" + extraHead + "\r\n")
                    .getBytes(StandardCharsets.ISO_8859_1));
            out.flush();
            InputStream in = s.getInputStream();
            StringBuilder got = new StringBuilder();
            // the proxy's answer first, then what goes through the tunnel
            byte[] buf = new byte[4096];
            int n = in.read(buf);
            got.append(new String(buf, 0, Math.max(n, 0), StandardCharsets.ISO_8859_1));
            if (got.toString().startsWith("HTTP/1.1 200") && !then.isEmpty()) {
                out.write(then.getBytes(StandardCharsets.ISO_8859_1));
                out.flush();
            }
            got.append(new String(in.readAllBytes(), StandardCharsets.ISO_8859_1));
            return got.toString();
        }
    }
}
