package com.superagent.runtime.sandbox;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A run as a Kubernetes pod: pinned to this node, RuntimeClass from the deployment, the run through Pod exec. */
class K8sSandboxTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void aRunGetsAPodOnThisNodeAndStartsInItThroughExec(@TempDir Path tmp) throws Exception {
        Path data = Files.createTempDirectory(Path.of("/tmp"), "sa-k8s-");
        Path log = Files.createTempFile(Path.of("/tmp"), "sa-k8s-log-", ".txt");
        Path manifestFile = Files.createTempFile(Path.of("/tmp"), "sa-k8s-manifest-", ".json");
        Path fake = Path.of("/tmp", "sa-k8s-kubectl-" + UUID.randomUUID() + ".sh");
        try {
            Files.writeString(fake, "#!/bin/sh\nprintf '%s\\n' \"$*\" >> '" + log + "'\n"
                    + "for a in \"$@\"; do if [ \"$a\" = \"create\" ]; then cat > '" + manifestFile + "'; break; fi; done\n"
                    + "exit 0\n");
            fake.toFile().setExecutable(true);
            Path ws = Files.createDirectories(tmp.resolve("ws"));
            K8sSandbox box = new K8sSandbox(fake.toString(), data, "1000:1000", Map.of(), "sa-agents",
                    "node-1", "runsc", "superagent-run:1");
            box.egress(new Sandbox.Egress("http://127.0.0.1:7001", java.util.Set.of(7001)));

            ProcessBuilder pb = new ProcessBuilder("/usr/bin/claude", "-p", "hi");
            pb.environment().clear();
            pb.environment().putAll(Map.of("PATH", "/usr/bin", "ANTHROPIC_API_KEY", "sk-secret"));
            Runnable stop = box.confine(pb, ws, List.of());

            assertThat(box.isolation()).isEqualTo("gvisor");
            List<String> exec = pb.command();
            assertThat(exec).startsWith(fake.toString(), "-n", "sa-agents", "exec", "-i");
            String pod = exec.get(5);
            assertThat(pod).startsWith("superagent-run-");
            assertThat(exec).containsSequence("--", System.getProperty("java.home") + "/bin/java");
            assertThat(exec).containsSequence(RunEntry.class.getName(), K8sSandbox.SLOT,
                    K8sSandbox.INSIDE + "/bridge.sock", "7001");
            assertThat(exec).noneMatch(a -> a.contains("sk-secret") || a.equals("hi"));
            assertThat(pb.environment()).isEmpty();

            String commands = Files.readString(log);
            assertThat(commands).contains("create -f -", "wait --for=condition=Ready pod/" + pod);

            JsonNode podJson = JSON.readTree(Files.readString(manifestFile));
            assertThat(podJson.path("kind").asText()).isEqualTo("Pod");
            assertThat(podJson.path("metadata").path("name").asText()).isEqualTo(pod);
            assertThat(podJson.path("metadata").path("labels").path(K8sSandbox.OWNER).asText()).isNotBlank();
            JsonNode spec = podJson.path("spec");
            assertThat(spec.path("runtimeClassName").asText()).isEqualTo("runsc");
            assertThat(spec.path("nodeName").asText()).isEqualTo("node-1");
            assertThat(spec.path("restartPolicy").asText()).isEqualTo("Never");
            assertThat(spec.path("automountServiceAccountToken").asBoolean()).isFalse();
            assertThat(spec.path("securityContext").path("runAsUser").asLong()).isEqualTo(1000);
            assertThat(spec.path("securityContext").path("runAsGroup").asLong()).isEqualTo(1000L);
            JsonNode container = spec.path("containers").get(0);
            assertThat(container.path("image").asText()).isEqualTo("superagent-run:1");
            assertThat(container.path("command").get(container.path("command").size() - 1).asText())
                    .isEqualTo(RunWait.class.getName());
            assertThat(container.path("securityContext").path("allowPrivilegeEscalation").asBoolean()).isFalse();
            assertThat(container.path("securityContext").path("capabilities").path("drop").get(0).asText())
                    .isEqualTo("ALL");
            assertThat(container.path("resources").path("limits").path("cpu").asText()).isEqualTo("2");
            assertThat(container.path("resources").path("limits").path("memory").asText()).isEqualTo("2048Mi");
            String manifest = Files.readString(manifestFile);
            assertThat(manifest).doesNotContain("sk-secret").doesNotContain("\"hi\"");
            assertThat(manifest).contains("\"path\":\"" + data.toAbsolutePath().normalize().resolve("sandbox") + "\"")
                    .contains("\"path\":\"" + ws.toAbsolutePath().normalize() + "\"")
                    .contains("\"mountPath\":\"/tmp\"");
            assertThat(manifest).contains("\"path\":\"" + data.toAbsolutePath().normalize() + "/k8s/slot-");

            try (var slots = Files.list(data.resolve("k8s"))) {
                Path specFile = slots.filter(d -> Files.isRegularFile(d.resolve("spec"))).findFirst().orElseThrow()
                        .resolve("spec");
                RunSpec written = RunSpec.parse(Files.readString(specFile));
                assertThat(written.argv).containsExactly("/usr/bin/claude", "-p", "hi");
                assertThat(written.env).containsEntry("ANTHROPIC_API_KEY", "sk-secret");
            }
            stop.run();
            assertThat(Files.readString(log)).contains("delete pod " + pod);
            try (var left = Files.list(data.resolve("k8s"))) {
                assertThat(left.toList()).as("the run's slot is gone").isEmpty();
            }
        } finally {
            DockerSandbox.deleteTree(data);
            Files.deleteIfExists(log);
            Files.deleteIfExists(manifestFile);
            Files.deleteIfExists(fake);
        }
    }

    @Test
    void startingRefusesUnlessTheDefaultDenyEgressPolicyIsApplied(@TempDir Path tmp) throws Exception {
        Path data = tmp.resolve("data");
        Path log = Files.createTempFile(Path.of("/tmp"), "sa-k8s-policy-", ".log");
        Path policyFile = Files.createTempFile(Path.of("/tmp"), "sa-k8s-policy-", ".json");
        Path fake = Path.of("/tmp", "sa-k8s-policy-kubectl-" + UUID.randomUUID() + ".sh");
        Path refuse = Path.of("/tmp", "sa-k8s-policy-refuse-" + UUID.randomUUID() + ".sh");
        try {
            Files.writeString(fake, "#!/bin/sh\nprintf '%s\\n' \"$*\" >> '" + log + "'\n"
                    + "for a in \"$@\"; do if [ \"$a\" = \"apply\" ]; then cat > '" + policyFile + "'; break; fi; done\n"
                    + "exit 0\n");
            fake.toFile().setExecutable(true);
            K8sSandbox box = new K8sSandbox(fake.toString(), data, "1000:1000", Map.of(), "sa-agents",
                    "node-1", "runsc", "superagent-run:1");
            box.ensureNetworkPolicy();
            assertThat(Files.readString(log)).contains("-n sa-agents apply -f -");
            JsonNode p = JSON.readTree(Files.readString(policyFile));
            assertThat(p.path("kind").asText()).isEqualTo("NetworkPolicy");
            assertThat(p.path("metadata").path("name").asText()).isEqualTo(K8sSandbox.NETWORK_POLICY);
            assertThat(p.path("spec").path("policyTypes").get(0).asText()).isEqualTo("Egress");
            assertThat(p.path("spec").path("egress")).isEmpty();
            assertThat(p.path("spec").path("podSelector").path("matchLabels").path(K8sSandbox.MANAGED).asText())
                    .isEqualTo("superagent");

            Files.writeString(refuse, "#!/bin/sh\nfor a in \"$@\"; do if [ \"$a\" = \"apply\" ]; then exit 1; fi; done\nexit 0\n");
            refuse.toFile().setExecutable(true);
            K8sSandbox denied = new K8sSandbox(refuse.toString(), data, "1000:1000", Map.of(), "sa-agents",
                    "node-1", null, null);
            assertThatThrownBy(denied::ensureNetworkPolicy)
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("NetworkPolicy");
        } finally {
            Files.deleteIfExists(fake);
            Files.deleteIfExists(refuse);
            Files.deleteIfExists(log);
            Files.deleteIfExists(policyFile);
        }
    }

    @Test
    void theRuntimeClassDecidesTheIsolationAndAnUnusableClusterRefusesToStart(@TempDir Path tmp) throws Exception {
        assertThat(K8sSandbox.isolationFor("runsc")).isEqualTo("gvisor");
        assertThat(K8sSandbox.isolationFor("gvisor")).isEqualTo("gvisor");
        assertThat(K8sSandbox.isolationFor("kata")).isEqualTo("microvm");
        assertThat(K8sSandbox.isolationFor("kata-firecracker")).isEqualTo("microvm");
        assertThat(K8sSandbox.isolationFor(null)).isEqualTo("docker");

        Path data = tmp.resolve("data");
        Path broken = Path.of("/tmp", "sa-k8s-broken-" + UUID.randomUUID() + ".sh");
        Path noRc = Path.of("/tmp", "sa-k8s-norc-" + UUID.randomUUID() + ".sh");
        try {
            Files.writeString(broken, "#!/bin/sh\nexit 1\n");
            broken.toFile().setExecutable(true);
            assertThatThrownBy(() -> K8sSandbox.start(broken.toString(), data, Map.of()))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("kubectl");

            Files.writeString(noRc, "#!/bin/sh\nif [ \"$1\" = \"get\" ]; then exit 1; fi\nexit 0\n");
            noRc.toFile().setExecutable(true);
            assertThatThrownBy(() -> K8sSandbox.start(noRc.toString(), data, Map.of(K8sSandbox.ENV_RUNTIME_CLASS, "kata")))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("RuntimeClass kata");
        } finally {
            Files.deleteIfExists(broken);
            Files.deleteIfExists(noRc);
        }
    }
}
