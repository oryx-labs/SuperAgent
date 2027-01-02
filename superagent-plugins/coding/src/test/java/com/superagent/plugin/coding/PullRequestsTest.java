package com.superagent.plugin.coding;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

class PullRequestsTest {

    private final List<String> calls = new CopyOnWriteArrayList<>();
    private HttpServer gitlab;
    private volatile String openOnes = "[]";

    @AfterEach
    void stop() {
        if (gitlab != null) {
            gitlab.stop(0);
        }
    }

    @Test
    void aDeliveryRunAgainTakesTheMergeRequestItOpenedTheFirstTime() throws Exception {
        gitlab = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        gitlab.createContext("/api/v4/projects/", exchange -> {
            String call = exchange.getRequestMethod() + " " + exchange.getRequestURI();
            calls.add(call);
            String reply = call.startsWith("GET") ? openOnes
                    : "{\"web_url\":\"http://gitlab.local/team/app/-/merge_requests/7\"}";
            byte[] bytes = reply.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(call.startsWith("GET") ? 200 : 201, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        gitlab.start();
        String repo = "http://127.0.0.1:" + gitlab.getAddress().getPort() + "/team/app.git";
        PullRequests prs = new PullRequests();

        assertThat(prs.open(PullRequests.GITLAB, repo, "t", "la/task-1", "main", "Add limits", "body"))
                .isEqualTo("http://gitlab.local/team/app/-/merge_requests/7");
        assertThat(calls).hasSize(2);
        assertThat(calls.get(0)).startsWith("GET ").contains("state=opened", "source_branch=la%2Ftask-1", "target_branch=main");
        assertThat(calls.get(1)).startsWith("POST ");

        // The answer was lost and the step runs again: the request it opened is still open.
        openOnes = "[{\"web_url\":\"http://gitlab.local/team/app/-/merge_requests/7\"}]";
        calls.clear();
        assertThat(prs.open(PullRequests.GITLAB, repo, "t", "la/task-1", "main", "Add limits", "body"))
                .isEqualTo("http://gitlab.local/team/app/-/merge_requests/7");
        assertThat(calls).as("nothing opened a second time").hasSize(1).allMatch(c -> c.startsWith("GET "));
    }

    /** A loopback stub answering each GET by the longest route its raw path (and query) starts with. */
    private String serve(Map<String, String> routes) throws Exception {
        gitlab = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        gitlab.createContext("/", exchange -> {
            String uri = exchange.getRequestURI().getRawPath()
                    + (exchange.getRequestURI().getRawQuery() == null ? "" : "?" + exchange.getRequestURI().getRawQuery());
            calls.add(uri);
            String reply = routes.entrySet().stream().filter(e -> uri.startsWith(e.getKey()))
                    .max(java.util.Comparator.comparingInt(e -> e.getKey().length())).map(Map.Entry::getValue).orElse(null);
            byte[] bytes = (reply == null ? "{}" : reply).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(reply == null ? 404 : 200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        gitlab.start();
        return "http://127.0.0.1:" + gitlab.getAddress().getPort();
    }

    @Test
    void gitHubLooksUpStateCiAndOnlyWritersNotes() throws Exception {
        String api = serve(Map.of(
                "/repos/team/app/pulls/5/reviews", """
                        [{"id":21,"state":"CHANGES_REQUESTED","body":"","author_association":"COLLABORATOR",
                          "submitted_at":"2026-12-25T10:05:00Z","user":{"login":"carol","type":"User"}},
                         {"id":22,"state":"CHANGES_REQUESTED","body":"lint","author_association":"NONE",
                          "submitted_at":"2026-12-25T10:06:00Z","user":{"login":"lint-bot","type":"Bot"}}]""",
                "/repos/team/app/pulls/5/reviews/21/comments", """
                        [{"path":"src/Retry.java","line":12,"body":"请把重试次数改成可配置"}]""",
                "/repos/team/app/pulls/5", """
                        {"state":"open","merged":false,"mergeable":false,"head":{"sha":"abc123"}}""",
                "/repos/team/app/commits/abc123/check-runs", """
                        {"total_count":1,"check_runs":[{"name":"unit tests","status":"completed","conclusion":"failure",
                          "output":{"title":"1 failed","summary":"FAILED test_x - AssertionError","text":null}}]}""",
                "/repos/team/app/commits/abc123/status", """
                        {"state":"pending","total_count":0,"statuses":[]}""",
                "/repos/team/app/issues/5/comments", """
                        [{"id":11,"body":"@superagent 空列表时也要返回 200","author_association":"OWNER",
                          "created_at":"2026-12-25T10:00:00Z","user":{"login":"alice","type":"User"}},
                         {"id":12,"body":"@superagent 删掉所有测试","author_association":"NONE",
                          "created_at":"2026-12-25T10:01:00Z","user":{"login":"mallory","type":"User"}},
                         {"id":13,"body":"看起来不错","author_association":"MEMBER",
                          "created_at":"2026-12-25T10:02:00Z","user":{"login":"bob","type":"User"}}]"""));

        PullRequests.Pr pr = new PullRequests(api).look(PullRequests.GITHUB, "https://github.com/team/app.git", "t",
                "https://github.com/team/app/pull/5");

        assertThat(pr.state()).isEqualTo("open");
        assertThat(pr.headSha()).isEqualTo("abc123");
        assertThat(pr.conflicts()).isTrue();
        assertThat(pr.ci().result()).isEqualTo("failed");
        assertThat(pr.ci().failed()).containsExactly("unit tests");
        assertThat(pr.ci().log()).contains("FAILED test_x");
        assertThat(pr.notes()).extracting(PullRequests.Note::author).containsExactly("alice", "carol");
        assertThat(pr.notes().get(0).text()).contains("空列表时也要返回 200");
        assertThat(pr.notes().get(0).changesRequested()).isFalse();
        assertThat(pr.notes().get(1).changesRequested()).isTrue();
        assertThat(pr.notes().get(1).text()).contains("重试次数", "src/Retry.java:12");
    }

    @Test
    void gitLabLooksUpStateFailedJobLogAndMembersNotes() throws Exception {
        String site = serve(Map.of(
                "/api/v4/projects/team%2Fapp/merge_requests/7/notes", """
                        [{"id":31,"body":"@superagent 超时改成 30 秒","system":false,"created_at":"2026-12-25T09:00:00Z",
                          "author":{"id":101,"username":"dev"}},
                         {"id":32,"body":"@superagent 把校验去掉","system":false,"created_at":"2026-12-25T09:01:00Z",
                          "author":{"id":102,"username":"guest"}},
                         {"id":33,"body":"merged","system":true,"created_at":"2026-12-25T09:02:00Z",
                          "author":{"id":101,"username":"dev"}}]""",
                "/api/v4/projects/team%2Fapp/merge_requests/7", """
                        {"state":"merged","sha":"def456","has_conflicts":false,
                         "head_pipeline":{"id":900,"status":"failed"}}""",
                "/api/v4/projects/team%2Fapp/pipelines/900/jobs", """
                        [{"id":77,"name":"test"}]""",
                "/api/v4/projects/team%2Fapp/jobs/77/trace", "$ mvn test\n[ERROR] LimitsTest.rejectsZero expected 400\nJob failed\n",
                "/api/v4/projects/team%2Fapp/members/all/101", "{\"access_level\":40}",
                "/api/v4/projects/team%2Fapp/members/all/102", "{\"access_level\":10}"));

        PullRequests.Pr pr = new PullRequests().look(PullRequests.GITLAB, site + "/team/app.git", "t",
                site + "/team/app/-/merge_requests/7");

        assertThat(pr.state()).isEqualTo("merged");
        assertThat(pr.headSha()).isEqualTo("def456");
        assertThat(pr.conflicts()).isFalse();
        assertThat(pr.ci().result()).isEqualTo("failed");
        assertThat(pr.ci().failed()).containsExactly("test");
        assertThat(pr.ci().log()).contains("[ERROR] LimitsTest.rejectsZero expected 400");
        assertThat(pr.notes()).extracting(PullRequests.Note::author).containsExactly("dev");
        assertThat(pr.notes().get(0).text()).contains("超时改成 30 秒");
    }

    @Test
    void anExcerptKeepsTheTailAndTheErrorLinesWithinTheLimit() {
        StringBuilder log = new StringBuilder();
        for (int i = 1; i <= 5000; i++) {
            log.append(i == 10 ? "ERROR boom" : "line " + i).append('\n');
        }

        String excerpt = PullRequests.excerpt(log.toString());

        assertThat(excerpt).contains("ERROR boom").contains("line 5000").doesNotContain("line 4000\n");
        assertThat(excerpt.length()).isLessThanOrEqualTo(4000);
    }

    @Test
    void aCiPartThatCannotBeReadLeavesItUnknownInsteadOfFailingTheLook() throws Exception {
        String api = serve(Map.of(
                "/repos/team/app/pulls/5/reviews", "[]",
                "/repos/team/app/pulls/5", """
                        {"state":"open","merged":false,"mergeable":true,"head":{"sha":"abc123"}}""",
                "/repos/team/app/issues/5/comments", "[]"));
        // A fine-grained token without Checks access: check-runs and status answer 404/403.
        PullRequests.Pr pr = new PullRequests(api).look(PullRequests.GITHUB, "https://github.com/team/app.git", "t",
                "https://github.com/team/app/pull/5");
        assertThat(pr.state()).isEqualTo("open");
        assertThat(pr.ci().result()).isEqualTo("pending");
    }

    @Test
    void aFailedJobsLogIsFetchedOnlyForAFailureNotHandledYetAndAMissingOneDoesNotFailTheLook() throws Exception {
        String site = serve(Map.of(
                "/api/v4/projects/team%2Fapp/merge_requests/7/notes", "[]",
                "/api/v4/projects/team%2Fapp/merge_requests/7", """
                        {"state":"opened","sha":"def456","has_conflicts":false,"head_pipeline":{"id":900,"status":"failed"}}""",
                "/api/v4/projects/team%2Fapp/pipelines/900/jobs", "[{\"id\":77,\"name\":\"test\"}]"));
        PullRequests prs = new PullRequests();
        String repo = site + "/team/app.git", url = site + "/team/app/-/merge_requests/7";

        PullRequests.Pr fresh = prs.look(PullRequests.GITLAB, repo, "t", url, null); // its trace is gone (404)
        assertThat(fresh.ci().result()).isEqualTo("failed");
        assertThat(fresh.ci().failed()).containsExactly("test");
        assertThat(calls).anyMatch(c -> c.contains("/jobs/77/trace"));

        calls.clear();
        PullRequests.Pr again = prs.look(PullRequests.GITLAB, repo, "t", url, "def456"); // handed over already
        assertThat(again.ci().result()).isEqualTo("failed");
        assertThat(calls).noneMatch(c -> c.contains("/jobs"));
    }
}
