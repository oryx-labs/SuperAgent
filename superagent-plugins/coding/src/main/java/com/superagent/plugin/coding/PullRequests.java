package com.superagent.plugin.coding;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Opens the pull request (GitHub) or merge request (GitLab) for a pushed branch, as the task owner, and looks it up
 * afterwards: its state, its CI result and what the people who may write to the repository asked of it.
 */
final class PullRequests {

    static final String GITHUB = "github";
    static final String GITLAB = "gitlab";

    // Never follow a redirect with the token on: it would carry it to wherever the response points.
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private final ObjectMapper json = new ObjectMapper();
    private final String githubApi;

    PullRequests() {
        this("https://api.github.com");
    }

    PullRequests(String githubApi) {
        this.githubApi = githubApi;
    }

    /**
     * Which of the owner's tokens may go to this remote: GitHub's only to github.com, GitLab's only to the exact site
     * that token was verified on (scheme included: a site authorized over http may be reached over http, one over
     * https never is); anything else gets none.
     */
    static String connectorFor(String repo, String gitlabSite) {
        String lower = repo == null ? "" : repo.strip().toLowerCase(java.util.Locale.ROOT);
        if (!lower.startsWith("https://") && !lower.startsWith("http://")) {
            return null;
        }
        String host = Workspace.host(repo);
        if (host.equals("github.com")) {
            return lower.startsWith("https://") ? GITHUB : null;
        }
        return gitlabSite != null && gitlabSite.equals(siteOf(repo)) ? GITLAB : null;
    }

    /** {@code scheme://host[:port]} of an http(s) remote. */
    static String siteOf(String repo) {
        URI u = URI.create(repo.strip());
        return u.getScheme().toLowerCase(java.util.Locale.ROOT) + "://" + u.getHost().toLowerCase(java.util.Locale.ROOT) + (u.getPort() > 0 ? ":" + u.getPort() : "");
    }

    /**
     * Returns the request's address; {@code connector} is what {@link #connectorFor} allowed for this remote. One already
     * open from this branch into {@code base} is the one returned: a delivery whose answer never came back (the network,
     * a restart) is run again, and the request it opened then must not make this one fail.
     */
    String open(String connector, String repo, String token, String branch, String base, String title, String body)
            throws IOException {
        String path = Workspace.path(repo);
        return GITHUB.equals(connector) ? github(path, token, branch, base, title, body)
                : gitlab(siteOf(repo), path, token, branch, base, title, body);
    }

    private String github(String path, String token, String branch, String base, String title, String body) throws IOException {
        String owner = path.substring(0, path.indexOf('/'));
        JsonNode open = send(HttpRequest.newBuilder(URI.create(githubApi + "/repos/" + path + "/pulls?state=open&head="
                        + query(owner + ":" + branch) + "&base=" + query(base)))
                .header("Authorization", "Bearer " + token).header("Accept", "application/vnd.github+json").GET().build());
        if (open.isArray() && !open.isEmpty()) {
            return open.get(0).path("html_url").asText();
        }
        String payload = json.writeValueAsString(Map.of("title", title, "head", branch, "base", base, "body", body));
        JsonNode r = send(HttpRequest.newBuilder(URI.create(githubApi + "/repos/" + path + "/pulls"))
                .header("Authorization", "Bearer " + token).header("Accept", "application/vnd.github+json")
                .POST(HttpRequest.BodyPublishers.ofString(payload)).build());
        return r.path("html_url").asText();
    }

    private String gitlab(String site, String path, String token, String branch, String base, String title, String body)
            throws IOException {
        String project = URLEncoder.encode(path, StandardCharsets.UTF_8);
        JsonNode open = send(HttpRequest.newBuilder(URI.create(site + "/api/v4/projects/" + project
                        + "/merge_requests?state=opened&source_branch=" + query(branch) + "&target_branch=" + query(base)))
                .header("PRIVATE-TOKEN", token).GET().build());
        if (open.isArray() && !open.isEmpty()) {
            return open.get(0).path("web_url").asText();
        }
        String payload = json.writeValueAsString(Map.of("title", title, "source_branch", branch, "target_branch", base,
                "description", body, "remove_source_branch", true));
        JsonNode r = send(HttpRequest.newBuilder(URI.create(site + "/api/v4/projects/" + project + "/merge_requests"))
                .header("PRIVATE-TOKEN", token).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload)).build());
        return r.path("web_url").asText();
    }

    /** One thing a person wrote on the request: a comment to {@code @superagent}, or a review asking for changes. */
    record Note(String id, Instant at, String author, String text, boolean changesRequested) {}

    /** {@code result}: passed, failed, pending or none (nothing runs on this commit); {@code log} is an excerpt. */
    record Ci(String result, List<String> failed, String log) {}

    /** {@code state}: open, merged or closed; {@code notes} oldest first, only from people who may write to it. */
    record Pr(String state, String headSha, boolean conflicts, Ci ci, List<Note> notes) {}

    private static final String MENTION = "@superagent";
    private static final Set<String> GITHUB_WRITERS = Set.of("OWNER", "MEMBER", "COLLABORATOR");
    private static final Set<String> GITHUB_FAILED = Set.of("failure", "timed_out", "cancelled");
    private static final int GITLAB_DEVELOPER = 30;
    private static final int EXCERPT_TAIL = 60;
    private static final int EXCERPT_MAX = 4000;
    private static final int TRACE_MAX = 1024 * 1024;
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(PullRequests.class);
    private static final Pattern ERROR_LINE = Pattern.compile("error|fail|exception|assert", Pattern.CASE_INSENSITIVE);

    /** Looks the request at {@code url} up again; {@code connector} is what {@link #connectorFor} allowed. */
    Pr look(String connector, String repo, String token, String url) throws IOException {
        return look(connector, repo, token, url, null);
    }

    /** {@code knownFailure}: the head commit whose CI failure was handed over already, whose logs are not fetched again. */
    Pr look(String connector, String repo, String token, String url, String knownFailure) throws IOException {
        String path = Workspace.path(repo);
        return GITHUB.equals(connector)
                ? lookOnGithub(path, token, number(url, "/pull/(\\d+)"))
                : lookOnGitlab(siteOf(repo), path, token, number(url, "/merge_requests/(\\d+)"), knownFailure);
    }

    private static String number(String url, String pattern) throws IOException {
        Matcher m = Pattern.compile(pattern).matcher(url == null ? "" : url);
        if (!m.find()) {
            throw new IOException("not a request address: " + url);
        }
        return m.group(1);
    }

    private Pr lookOnGithub(String path, String token, String n) throws IOException {
        String repo = githubApi + "/repos/" + path;
        JsonNode pr = send(github(repo + "/pulls/" + n, token));
        String sha = pr.path("head").path("sha").asText();
        String state = pr.path("merged").asBoolean() ? "merged" : "closed".equals(pr.path("state").asText()) ? "closed" : "open";
        List<Note> notes = new ArrayList<>();
        for (JsonNode c : send(github(repo + "/issues/" + n + "/comments?per_page=100", token))) {
            if (githubWriter(c) && mentions(c.path("body").asText())) {
                notes.add(new Note("c" + c.path("id").asText(), Instant.parse(c.path("created_at").asText()),
                        c.path("user").path("login").asText(), c.path("body").asText(), false));
            }
        }
        for (JsonNode r : send(github(repo + "/pulls/" + n + "/reviews?per_page=100", token))) {
            if (githubWriter(r) && "CHANGES_REQUESTED".equals(r.path("state").asText())) {
                notes.add(new Note("r" + r.path("id").asText(), Instant.parse(r.path("submitted_at").asText()),
                        r.path("user").path("login").asText(), reviewText(repo, n, r, token), true));
            }
        }
        notes.sort(Comparator.comparing(Note::at));
        return new Pr(state, sha, pr.path("mergeable").isBoolean() && !pr.path("mergeable").asBoolean(),
                githubCi(repo, sha, token), List.copyOf(notes));
    }

    /** A review's own words and its comments on lines of the change (where most of what it asks usually is). */
    private String reviewText(String repo, String n, JsonNode review, String token) {
        StringBuilder b = new StringBuilder(review.path("body").asText());
        try {
            for (JsonNode c : send(github(repo + "/pulls/" + n + "/reviews/" + review.path("id").asText() + "/comments", token))) {
                b.append(b.isEmpty() ? "" : "\n").append(c.path("path").asText())
                        .append(c.hasNonNull("line") ? ":" + c.path("line").asText() : "").append(" ").append(c.path("body").asText());
            }
        } catch (IOException e) {
            LOG.info("review comments of {} not read: {}", repo, e.getMessage());
        }
        return b.toString();
    }

    /** CI on {@code sha}; a part the token may not read (Checks on a fine-grained token) leaves it pending, not failed. */
    private Ci githubCi(String repo, String sha, String token) {
        List<String> failed = new ArrayList<>();
        StringBuilder log = new StringBuilder();
        boolean any = false, running = false;
        JsonNode runs = optional(github(repo + "/commits/" + sha + "/check-runs?per_page=100", token));
        running = runs.isMissingNode();
        for (JsonNode run : runs.path("check_runs")) {
            any = true;
            if (GITHUB_FAILED.contains(run.path("conclusion").asText())) {
                failed.add(run.path("name").asText());
                JsonNode out = run.path("output");
                log.append("== ").append(run.path("name").asText()).append('\n');
                for (String part : List.of("title", "summary", "text")) {
                    if (out.hasNonNull(part)) {
                        log.append(out.get(part).asText()).append('\n');
                    }
                }
            } else if (!"completed".equals(run.path("status").asText())) {
                running = true;
            }
        }
        JsonNode combined = optional(github(repo + "/commits/" + sha + "/status", token));
        running = running || combined.isMissingNode();
        for (JsonNode st : combined.path("statuses")) {
            any = true;
            String s = st.path("state").asText();
            if ("failure".equals(s) || "error".equals(s)) {
                failed.add(st.path("context").asText());
                log.append("== ").append(st.path("context").asText()).append('\n')
                        .append(st.path("description").asText()).append('\n');
            } else if ("pending".equals(s)) {
                running = true;
            }
        }
        String result = !failed.isEmpty() ? "failed" : running ? "pending" : any ? "passed" : "none";
        return new Ci(result, List.copyOf(failed), excerpt(log.toString()));
    }

    private static boolean githubWriter(JsonNode item) {
        return GITHUB_WRITERS.contains(item.path("author_association").asText())
                && !"Bot".equals(item.path("user").path("type").asText());
    }

    private HttpRequest github(String url, String token) {
        return HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20))
                .header("Authorization", "Bearer " + token).header("Accept", "application/vnd.github+json").GET().build();
    }

    private Pr lookOnGitlab(String site, String path, String token, String iid, String knownFailure) throws IOException {
        String project = site + "/api/v4/projects/" + URLEncoder.encode(path, StandardCharsets.UTF_8);
        JsonNode mr = send(gitlab(project + "/merge_requests/" + iid, token));
        String state = switch (mr.path("state").asText()) {
            case "merged" -> "merged";
            case "closed", "locked" -> "closed";
            default -> "open";
        };
        Map<String, Boolean> writers = new HashMap<>();
        List<Note> notes = new ArrayList<>();
        for (JsonNode n : send(gitlab(project + "/merge_requests/" + iid + "/notes?sort=asc&order_by=created_at&per_page=100", token))) {
            if (n.path("system").asBoolean() || !mentions(n.path("body").asText())) {
                continue;
            }
            String user = n.path("author").path("id").asText();
            if (writers.computeIfAbsent(user, u -> gitlabWriter(project, u, token))) {
                notes.add(new Note("n" + n.path("id").asText(), Instant.parse(n.path("created_at").asText()),
                        n.path("author").path("username").asText(), n.path("body").asText(), false));
            }
        }
        notes.sort(Comparator.comparing(Note::at));
        return new Pr(state, mr.path("sha").asText(), mr.path("has_conflicts").asBoolean(),
                gitlabCi(project, mr.path("head_pipeline"), token, mr.path("sha").asText().equals(knownFailure)),
                List.copyOf(notes));
    }

    private Ci gitlabCi(String project, JsonNode pipeline, String token, boolean handedOver) throws IOException {
        if (pipeline.isMissingNode() || pipeline.isNull()) {
            return new Ci("none", List.of(), "");
        }
        String status = pipeline.path("status").asText();
        if (!"failed".equals(status)) {
            return new Ci("success".equals(status) ? "passed" : "pending", List.of(), "");
        }
        if (handedOver) {
            return new Ci("failed", List.of(), ""); // its logs went to a fix round already
        }
        List<String> failed = new ArrayList<>();
        StringBuilder log = new StringBuilder();
        for (JsonNode job : send(gitlab(project + "/pipelines/" + pipeline.path("id").asText() + "/jobs?scope[]=failed", token))) {
            failed.add(job.path("name").asText());
            if (failed.size() <= 3) {
                log.append("== ").append(job.path("name").asText()).append('\n')
                        .append(trace(gitlab(project + "/jobs/" + job.path("id").asText() + "/trace", token))).append('\n');
            }
        }
        return new Ci("failed", List.copyOf(failed), excerpt(log.toString()));
    }

    /** Developer or above on the project (inherited from a group included); anyone the lookup fails for is not. */
    private boolean gitlabWriter(String project, String user, String token) {
        try {
            return send(gitlab(project + "/members/all/" + user, token)).path("access_level").asInt() >= GITLAB_DEVELOPER;
        } catch (IOException e) {
            return false;
        }
    }

    /** A job's log, its last {@value #TRACE_MAX} bytes at most; a log that is gone (erased, expired) is said so. */
    private String trace(HttpRequest request) {
        try {
            HttpResponse<java.io.InputStream> resp = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (java.io.InputStream in = resp.body()) {
                if (resp.statusCode() >= 300) {
                    return "（这个作业的日志取不到：HTTP " + resp.statusCode() + "）";
                }
                byte[] window = new byte[TRACE_MAX];
                int filled = 0;
                byte[] chunk = new byte[64 * 1024];
                for (int r; (r = in.read(chunk)) > 0; ) {
                    if (filled + r > TRACE_MAX) { // keep the end: the failure is near it
                        int drop = filled + r - TRACE_MAX;
                        System.arraycopy(window, drop, window, 0, filled - drop);
                        filled -= drop;
                    }
                    System.arraycopy(chunk, 0, window, filled, r);
                    filled += r;
                }
                return new String(window, 0, filled, StandardCharsets.UTF_8);
            }
        } catch (IOException e) {
            return "（这个作业的日志取不到：" + e.getMessage() + "）";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "（这个作业的日志取不到）";
        }
    }

    /** The answer, or a missing node when there is none to read. */
    private JsonNode optional(HttpRequest request) {
        try {
            return send(request);
        } catch (IOException e) {
            LOG.info("{} not read: {}", request.uri().getPath(), e.getMessage());
            return com.fasterxml.jackson.databind.node.MissingNode.getInstance();
        }
    }

    private HttpRequest gitlab(String url, String token) {
        return HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20)).header("PRIVATE-TOKEN", token).GET().build();
    }

    private static boolean mentions(String body) {
        return body.toLowerCase(Locale.ROOT).contains(MENTION);
    }

    /**
     * What a model needs from a CI log: its last lines, plus the earlier lines that name an error, in their order and at
     * most {@value #EXCERPT_MAX} characters (the end kept when it must be cut). Terminal colour codes are dropped.
     */
    static String excerpt(String log) {
        if (log == null || log.isBlank()) {
            return "";
        }
        String[] lines = log.replaceAll("\u001B\\[[0-9;]*[A-Za-z]", "").replace("\r", "").split("\n");
        Set<Integer> keep = new LinkedHashSet<>();
        for (int i = 0; i < lines.length; i++) {
            if (i >= lines.length - EXCERPT_TAIL || ERROR_LINE.matcher(lines[i]).find()) {
                keep.add(i);
            }
        }
        StringBuilder out = new StringBuilder();
        for (int i : keep) {
            out.append(lines[i]).append('\n');
        }
        if (out.length() <= EXCERPT_MAX) {
            return out.toString();
        }
        String end = out.substring(out.length() - EXCERPT_MAX);
        int cut = end.indexOf('\n');
        return cut >= 0 && cut < end.length() - 1 ? end.substring(cut + 1) : end;
    }

    /**
     * The repository is there, readable with the owner's token, and has {@code branch} when one is named. Asked of its
     * host's API, the one merge requests are opened on: the control plane runs no git of its own.
     */
    void reachable(String connector, String repo, String token, String branch) {
        String path = Workspace.path(repo);
        String project, branchUrl;
        if (GITHUB.equals(connector)) {
            project = githubApi + "/repos/" + path;
            branchUrl = project + "/branches/";
        } else {
            project = siteOf(repo) + "/api/v4/projects/" + URLEncoder.encode(path, StandardCharsets.UTF_8);
            branchUrl = project + "/repository/branches/";
        }
        int found = status(project, connector, token);
        Integer hasBranch = found == 200 && branch != null
                ? status(branchUrl + URLEncoder.encode(branch, StandardCharsets.UTF_8), connector, token) : null;
        String problem = problem(repo, branch, found, hasBranch);
        if (problem != null) {
            throw new IllegalArgumentException(problem);
        }
    }

    /** What is wrong, in the owner's words, from the two answers (-1: no answer at all); null when nothing is. */
    static String problem(String repo, String branch, int project, Integer branchStatus) {
        if (project == -1) {
            return "连不上 " + siteOf(repo) + "：请确认这台服务器能访问它";
        }
        if (project == 401) {
            return "你授权的令牌在 " + siteOf(repo) + " 上不能用了：请到「连接」页更换（要带 api 和 write_repository 权限）";
        }
        if (project == 403 || project == 404) {
            return "读不到仓库 " + repo + "：请确认地址对、仓库存在，并且你授权的账号有权限访问";
        }
        if (project != 200) {
            return "检查仓库 " + repo + " 时出错（HTTP " + project + "），请稍后再试";
        }
        if (branchStatus != null && branchStatus == 404) {
            return "仓库 " + repo + " 里没有分支 " + branch;
        }
        return null;
    }

    private int status(String url, String connector, String token) {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20)).GET();
        b = GITHUB.equals(connector) ? b.header("Authorization", "Bearer " + token).header("Accept", "application/vnd.github+json")
                : b.header("PRIVATE-TOKEN", token);
        try {
            return http.send(b.build(), HttpResponse.BodyHandlers.discarding()).statusCode();
        } catch (IOException e) {
            LOG.info("checking {} failed: {}", url, e.toString());
            return -1;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return -1;
        }
    }

    private static String query(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private JsonNode send(HttpRequest request) throws IOException {
        return json.readTree(text(request));
    }

    private String text(HttpRequest request) throws IOException {
        try {
            HttpResponse<String> resp = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 300) {
                throw new IOException("HTTP " + resp.statusCode() + "：" + Git.tail(resp.body(), 400));
            }
            return resp.body();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted", e);
        }
    }
}
