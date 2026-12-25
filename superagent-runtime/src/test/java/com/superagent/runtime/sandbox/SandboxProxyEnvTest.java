package com.superagent.runtime.sandbox;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** A run's proxy URL names the run while it is confined, so an egress refusal can say which run it was. */
class SandboxProxyEnvTest {

    @Test
    void theProxyUrlCarriesTheRunOnlyWhileItIsConfined() {
        Sandbox.Egress egress = new Sandbox.Egress("http://127.0.0.1:3128", Set.of());
        Map<String, String> env = new HashMap<>();
        Sandbox.proxyEnv(env, egress);
        assertThat(env.get("HTTP_PROXY")).isEqualTo("http://127.0.0.1:3128");
        assertThat(env.get("HTTPS_PROXY")).isEqualTo("http://127.0.0.1:3128");

        try (Sandbox.RunScope scope = Sandbox.withRun("run-42")) {
            Map<String, String> inside = new HashMap<>();
            Sandbox.proxyEnv(inside, egress);
            assertThat(inside.get("HTTP_PROXY")).isEqualTo("http://run-42@127.0.0.1:3128");
            assertThat(inside.get("https_proxy")).isEqualTo("http://run-42@127.0.0.1:3128");
            try (Sandbox.RunScope inner = Sandbox.withRun("run-7")) {
                Map<String, String> nested = new HashMap<>();
                Sandbox.proxyEnv(nested, egress);
                assertThat(nested.get("HTTP_PROXY")).isEqualTo("http://run-7@127.0.0.1:3128");
            }
            Map<String, String> again = new HashMap<>();
            Sandbox.proxyEnv(again, egress);
            assertThat(again.get("HTTP_PROXY")).isEqualTo("http://run-42@127.0.0.1:3128");
        }
        Map<String, String> after = new HashMap<>();
        Sandbox.proxyEnv(after, egress);
        assertThat(after.get("HTTP_PROXY")).isEqualTo("http://127.0.0.1:3128");
    }
}
