package com.superagent.worker;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/** A Worker learns the cluster's routers and keeps one connection to each, never two to the same router. */
class RouterConnectionsTest {

    @Test
    void itConnectsToEachRouterOnceAndSkipsTheOneItIsOn() throws Exception {
        List<URI> connected = new CopyOnWriteArrayList<>();
        RouterConnections routers = new RouterConnections(WorkerCredential.of("lwk_x"), (server, http, session) -> {
            connected.add(server);
            return new RouterConnections.Connection() {
                @Override public void start() { }
                @Override public void reregister(String why) { }
                @Override public void close() { }
            };
        }, true); // this deployment allowed plain http on its network
        try {
            RouterConnections.Link first = routers.add("http://127.0.0.1:18080", false); // this machine's own router
            assertThat(routers.primary()).isSameAs(first);

            // The router it is on answers as r1 and lists r1 (by its LAN address) and r2.
            var answer = new ObjectMapper().readTree("""
                    {"self":"r1","routers":[{"node":"r1","url":"http://10.0.0.1:18080"},
                                           {"node":"r2","url":"http://10.0.0.2:18080"}]}""");
            routers.learn(first, answer);
            assertThat(connected).extracting(URI::toString).containsExactly(
                    "ws://127.0.0.1:18080/api/v1/worker/connect", "ws://10.0.0.2:18080/api/v1/worker/connect");
            assertThat(routers.links()).extracting(l -> l.node).containsExactly("r1", "r2");

            // Asked again: nothing new.
            routers.learn(routers.links().get(1), answer);
            assertThat(routers.links()).hasSize(2);
            assertThat(routers.routers()).as("no session up yet").isEmpty();
        } finally {
            routers.close();
        }
    }

    @Test
    void withoutPlainAllowedAPlainLanRouterIsNotConnected() throws Exception {
        List<URI> connected = new CopyOnWriteArrayList<>();
        RouterConnections routers = new RouterConnections(WorkerCredential.of("cluster:w1:s"), (server, http, session) -> {
            connected.add(server);
            return new RouterConnections.Connection() {
                @Override public void start() { }
                @Override public void reregister(String why) { }
                @Override public void close() { }
            };
        }, false);
        try {
            RouterConnections.Link first = routers.add("https://r1.example", false);
            routers.learn(first, new ObjectMapper().readTree("""
                    {"self":"r1","routers":[{"node":"r2","url":"http://10.0.0.2:18080"},
                                           {"node":"r3","url":"https://r3.example"}]}"""));
            assertThat(connected).extracting(URI::toString).containsExactly(
                    "wss://r1.example/api/v1/worker/connect", "wss://r3.example/api/v1/worker/connect");
        } finally {
            routers.close();
        }
    }
}
