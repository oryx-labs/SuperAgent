package com.superagent.plugin.coding;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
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
}
