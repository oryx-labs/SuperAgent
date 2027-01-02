package com.superagent.plugin.coding;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A GitLab on loopback for one project, {@code team/app}: its repository served over http by {@code git http-backend}
 * (clone, fetch and push work as against the real one), and its API answered from {@link #api}, by the longest route
 * the request's raw path and query start with. Opening a merge request makes it the open one.
 */
final class GitLabStub implements AutoCloseable {

    static final String PROJECT = "/api/v4/projects/team%2Fapp";
    final Map<String, String> api = new ConcurrentHashMap<>();
    private final HttpServer server;
    private final Path root;

    GitLabStub(Path root, Path seed) throws Exception {
        this.root = root;
        Path bare = Files.createDirectories(root.resolve("team"));
        run(root, "git", "clone", "-q", "--bare", seed.toString(), bare.resolve("app.git").toString());
        run(bare.resolve("app.git"), "git", "config", "http.receivepack", "true");
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", this::handle);
        server.start();
        api.put(PROJECT + "/merge_requests?", "[]");
    }

    String site() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    String repo() {
        return site() + "/team/app.git";
    }

    Path bare() {
        return root.resolve("team").resolve("app.git");
    }

    /** The merge request as the API shows it now. */
    void mr(String state, boolean conflicts, String pipeline) {
        String sha = head("refs/heads/" + branch());
        api.put(PROJECT + "/merge_requests/1", """
                {"state":"%s","sha":"%s","has_conflicts":%s,"head_pipeline":%s}""".formatted(state, sha, conflicts,
                pipeline == null ? "null" : "{\"id\":9,\"status\":\"" + pipeline + "\"}"));
    }

    /** The one branch other than main: the task's. */
    String branch() {
        return run(bare(), "git", "for-each-ref", "--format=%(refname:short)", "refs/heads/").lines()
                .filter(b -> !b.equals("main")).findFirst().orElseThrow();
    }

    String head(String ref) {
        return run(bare(), "git", "rev-parse", ref).strip();
    }

    @Override
    public void close() {
        server.stop(0);
    }

    private void handle(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getRawPath();
        String query = ex.getRequestURI().getRawQuery();
        try (ex) {
            if (path.startsWith("/team/app.git")) {
                git(ex, path, query);
                return;
            }
            String uri = path + (query == null ? "" : "?" + query);
            if (ex.getRequestMethod().equals("POST") && path.equals(PROJECT + "/merge_requests")) {
                String mr = "{\"iid\":1,\"web_url\":\"" + site() + "/team/app/-/merge_requests/1\"}";
                api.put(PROJECT + "/merge_requests?", "[" + mr + "]");
                reply(ex, 201, mr.getBytes(StandardCharsets.UTF_8));
                return;
            }
            String body = api.entrySet().stream().filter(e -> uri.startsWith(e.getKey()))
                    .max(Comparator.comparingInt(e -> e.getKey().length())).map(Map.Entry::getValue).orElse(null);
            reply(ex, body == null ? 404 : 200, (body == null ? "{}" : body).getBytes(StandardCharsets.UTF_8));
        }
    }

    /** git's smart http, through git http-backend as a CGI. */
    private void git(HttpExchange ex, String path, String query) throws IOException {
        ProcessBuilder pb = new ProcessBuilder("git", "http-backend");
        Map<String, String> env = pb.environment();
        env.put("GIT_PROJECT_ROOT", root.toString());
        env.put("GIT_HTTP_EXPORT_ALL", "1");
        env.put("PATH_INFO", URLDecoder.decode(path, StandardCharsets.UTF_8));
        env.put("REQUEST_METHOD", ex.getRequestMethod());
        env.put("QUERY_STRING", query == null ? "" : query);
        env.put("REMOTE_USER", "t");
        env.put("REMOTE_ADDR", "127.0.0.1");
        String type = ex.getRequestHeaders().getFirst("Content-Type");
        env.put("CONTENT_TYPE", type == null ? "" : type);
        String encoding = ex.getRequestHeaders().getFirst("Content-Encoding");
        if (encoding != null) {
            env.put("HTTP_CONTENT_ENCODING", encoding);
        }
        String protocol = ex.getRequestHeaders().getFirst("Git-Protocol");
        if (protocol != null) {
            env.put("GIT_PROTOCOL", protocol);
        }
        byte[] in = ex.getRequestBody().readAllBytes();
        env.put("CONTENT_LENGTH", String.valueOf(in.length));
        Process p = pb.redirectError(ProcessBuilder.Redirect.DISCARD).start();
        Thread feed = Thread.ofVirtual().start(() -> {
            try (OutputStream o = p.getOutputStream()) {
                o.write(in);
            } catch (IOException ignored) {
                // the backend stopped reading: its answer says why
            }
        });
        byte[] out;
        try (InputStream o = p.getInputStream()) {
            out = o.readAllBytes();
        }
        try {
            feed.join();
            p.waitFor();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        int split = indexOf(out, "\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
        int status = 200;
        for (String h : new String(out, 0, split, StandardCharsets.ISO_8859_1).split("\r\n")) {
            int colon = h.indexOf(':');
            String name = h.substring(0, colon).strip(), value = h.substring(colon + 1).strip();
            if (name.equalsIgnoreCase("Status")) {
                status = Integer.parseInt(value.substring(0, 3));
            } else {
                ex.getResponseHeaders().add(name, value);
            }
        }
        byte[] body = java.util.Arrays.copyOfRange(out, split + 4, out.length);
        reply(ex, status, body);
    }

    private static void reply(HttpExchange ex, int status, byte[] body) throws IOException {
        ex.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        if (body.length > 0) {
            ex.getResponseBody().write(body);
        }
    }

    private static int indexOf(byte[] data, byte[] what) {
        outer:
        for (int i = 0; i <= data.length - what.length; i++) {
            for (int j = 0; j < what.length; j++) {
                if (data[i + j] != what[j]) {
                    continue outer;
                }
            }
            return i;
        }
        throw new IllegalStateException("no CGI header end in " + new String(data, StandardCharsets.UTF_8));
    }

    static String run(Path dir, String... cmd) {
        try {
            Process p = new ProcessBuilder(cmd).directory(dir.toFile()).redirectErrorStream(true).start();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            p.getInputStream().transferTo(out);
            if (p.waitFor() != 0) {
                throw new IllegalStateException(String.join(" ", cmd) + ": " + out);
            }
            return out.toString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
