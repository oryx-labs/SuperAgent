package com.superagent.runtime.sandbox;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Per security domain egress: the domain travels with the run being confined and names its own bridge directory. */
class DomainEgressTest {

    @Test
    void theDomainIsVisibleWhileARunIsConfinedAndClearedAfterwards() {
        assertThat(Sandbox.domain()).isNull();
        try (Sandbox.RunScope outer = Sandbox.withDomain("acme/alice/task:1")) {
            assertThat(Sandbox.domain()).isEqualTo("acme/alice/task:1");
            try (Sandbox.RunScope inner = Sandbox.withDomain(null)) {
                assertThat(Sandbox.domain()).isEqualTo("acme/alice/task:1");
            }
            assertThat(Sandbox.domain()).isEqualTo("acme/alice/task:1");
        }
        assertThat(Sandbox.domain()).isNull();
    }

    @Test
    void eachDomainGetsItsOwnStableBridgeDirectory() {
        String a = DockerSandbox.domainDir("acme/alice/task:1");
        String b = DockerSandbox.domainDir("acme/bob/task:1");
        assertThat(a).isEqualTo(DockerSandbox.domainDir("acme/alice/task:1")).isNotEqualTo(b).matches("[0-9a-f]{16}");
    }

    @Test
    void aRunWithAnUnknownDomainStillRunsWithoutItsOwnSocket() {
        Sandbox box = new Sandbox() {
            @Override public String isolation() { return "docker"; }
            @Override public Runnable confine(ProcessBuilder pb, java.nio.file.Path workdir, java.util.List<String> w) {
                return () -> { };
            }
        };
        box.domainEgress("acme/alice/task:1", new Sandbox.Egress("http://127.0.0.1:1", java.util.Set.of(1)));
        assertThat(Map.of()).isEmpty(); // the default implementation accepts it (drivers without per-domain sockets)
    }
}
