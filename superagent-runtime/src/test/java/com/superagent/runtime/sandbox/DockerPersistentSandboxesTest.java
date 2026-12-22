package com.superagent.runtime.sandbox;

import com.superagent.core.sandbox.SandboxDriver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Persistent sandboxes: the container a sandbox is made as, its volumes and the keys it accepts. */
class DockerPersistentSandboxesTest {

    private static DockerPersistentSandboxes driver(Path data, String isolation, String runtime) {
        return new DockerPersistentSandboxes("/usr/bin/docker", data, "1000:1000", Map.of(), isolation, runtime);
    }

    private static SandboxDriver.Spec spec(Path data, String sandbox, String key, String isolation) {
        return new SandboxDriver.Spec(sandbox, key, isolation, 2.0, 2048, 5);
    }

    @Test
    void theContainerKeepsTheVolumesAndLimitsOfADedicatedSandbox(@TempDir Path tmp) throws Exception {
        DockerPersistentSandboxes d = driver(tmp, "gvisor", "runsc");
        SandboxDriver.Spec spec = spec(tmp, "sb-1", "acme/alice", "gvisor");
        Path base = tmp.resolve("sandboxes").resolve("acme").resolve("alice");

        List<String> args = d.createCommand(spec, "superagent-box-sb-1", base.resolve("work"), base.resolve("home"));

        assertThat(args).containsSequence("/usr/bin/docker", "create", "--init", "--name", "superagent-box-sb-1");
        assertThat(args).containsSequence("--label", DockerSandbox.OWNER + "=" + tmp.toAbsolutePath().normalize())
                .containsSequence("--label", DockerPersistentSandboxes.PERSISTENT_LABEL + "=1")
                .containsSequence("--label", DockerPersistentSandboxes.SANDBOX_LABEL + "=sb-1")
                .containsSequence("--label", DockerPersistentSandboxes.KEY_LABEL + "=acme/alice");
        assertThat(args).containsSequence("--user", "1000:1000").containsSequence("--network", "none")
                .contains("no-new-privileges").containsSequence("--cpus", "2")
                .containsSequence("--memory", "2048m").containsSequence("--memory-swap", "2048m")
                .containsSequence("--runtime", "runsc").containsSequence("-w", base.resolve("work").toString());
        // Both volumes are mounted at the same paths as on the Worker, writable; /usr is read-only.
        assertThat(args).containsSequence("-v", base.resolve("work") + ":" + base.resolve("work"))
                .containsSequence("-v", base.resolve("home") + ":" + base.resolve("home"))
                .containsSequence("-v", "/usr:/usr:ro")
                .containsSequence("-e", "HOME=" + base.resolve("home"))
                .doesNotContain("/tmp/other:" + base.resolve("work"));
        // No relay when the Worker's services aren't up: it just sleeps until commands run in it.
        assertThat(args.subList(args.indexOf(DockerSandbox.IMAGE) + 1, args.size()))
                .containsExactly("/bin/sleep", "infinity");
    }

    @Test
    void withTheRelayItReachesTheWorkersOwnPorts(@TempDir Path tmp) throws Exception {
        DockerPersistentSandboxes d = driver(tmp, "docker", null);
        Files.createDirectories(tmp.resolve("sandbox"));
        d.egress(new Sandbox.Egress("http://127.0.0.1:7001", java.util.Set.of(7001, 7002)));
        SandboxDriver.Spec spec = spec(tmp, "sb-2", "acme/alice", "docker");
        Path base = tmp.resolve("sandboxes").resolve("acme").resolve("alice");

        List<String> args = d.createCommand(spec, "superagent-box-sb-2", base.resolve("work"), base.resolve("home"));
        String jdk = System.getProperty("java.home");

        assertThat(args).doesNotContain("--runtime");
        assertThat(args).containsSequence("-v", tmp.resolve("sandbox") + ":" + DockerSandbox.INSIDE + ":ro")
                .containsSequence("-v", jdk + ":" + jdk + ":ro");
        assertThat(args.subList(args.indexOf(DockerSandbox.IMAGE) + 1, args.size()))
                .startsWith(jdk + "/bin/java")
                .containsSequence(RunRelay.class.getName(), DockerSandbox.INSIDE + "/bridge.sock", "7001,7002", "--",
                        "/bin/sleep", "infinity");
    }

    @Test
    void keysStayInsideTheSandboxDirectory() {
        assertThat(DockerPersistentSandboxes.validKey("acme/alice")).isTrue();
        assertThat(DockerPersistentSandboxes.validKey("acme/projects/p-1")).isTrue();
        assertThat(DockerPersistentSandboxes.validKey("acme")).isFalse();
        assertThat(DockerPersistentSandboxes.validKey("acme/../other")).isFalse();
        assertThat(DockerPersistentSandboxes.validKey("/etc/passwd")).isFalse();
        assertThat(DockerPersistentSandboxes.validKey("acme/a/b/c/d")).isFalse();
        assertThatThrownBy(() -> driver(Path.of("/tmp"), "docker", null).ensure(
                new SandboxDriver.Spec("sb-1", "acme/../x", "docker", 2.0, 2048, 5)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> driver(Path.of("/tmp"), "docker", null).ensure(
                new SandboxDriver.Spec("sb-1", "acme/alice", "gvisor", 2.0, 2048, 5)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theDockerCliNeverInheritsTheRunsDangerousEnvironment(@TempDir Path tmp) {
        DockerPersistentSandboxes d = driver(tmp, "docker", null);
        ProcessBuilder pb = new ProcessBuilder("/usr/bin/claude", "-p", "hi");
        pb.environment().clear();
        pb.environment().put("LD_PRELOAD", "/tmp/evil.so");
        pb.environment().put("NODE_OPTIONS", "--require /tmp/evil.js");
        pb.environment().put("PATH", "/opt/cli/bin:/usr/bin");
        pb.environment().put("SAFE_SETTING", "1");
        pb.environment().put("DOCKER_HOST", "unix:///tmp/evil.sock");

        d.confine(pb, "superagent-box-sb-1", 2);

        assertThat(pb.command()).containsSequence("-e", "SAFE_SETTING")
                .containsSequence("-e", "PATH=/opt/cli/bin:/usr/bin")
                .doesNotContain("LD_PRELOAD", "NODE_OPTIONS", "DOCKER_HOST");
        assertThat(pb.environment()).doesNotContainKeys("LD_PRELOAD", "NODE_OPTIONS")
                .containsEntry("SAFE_SETTING", "1");
        assertThat(pb.command()).doesNotContain("/tmp/evil.so", "/tmp/evil.js", "unix:///tmp/evil.sock");
        assertThat(DockerPersistentSandboxes.unsafeEnvName("LD_LIBRARY_PATH")).isTrue();
        assertThat(DockerPersistentSandboxes.unsafeEnvName("NODE_OPTIONS")).isTrue();
        assertThat(DockerPersistentSandboxes.unsafeEnvName("SAFE_SETTING")).isFalse();
    }

    @Test
    void aSandboxRefusesRunsOverItsConcurrentLimitUntilOneEnds(@TempDir Path tmp) {
        DockerPersistentSandboxes d = driver(tmp, "docker", null);
        ProcessBuilder a = new ProcessBuilder("/bin/echo", "a");
        ProcessBuilder b = new ProcessBuilder("/bin/echo", "b");
        ProcessBuilder c = new ProcessBuilder("/bin/echo", "c");
        Runnable endA = d.confine(a, "superagent-box-sb-1", 1);
        assertThatThrownBy(() -> d.confine(b, "superagent-box-sb-1", 1))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("concurrent-run limit");
        endA.run();
        Runnable endB = d.confine(b, "superagent-box-sb-1", 1);
        endB.run();
        assertThat(d.confine(c, "superagent-box-sb-1", 1)).isNotNull();
    }

    @Test
    void diskAndCpuValuesAreReadFromDockersOutput() {
        assertThat(DockerPersistentSandboxes.megabytes("12.5MiB")).isEqualTo(13);
        assertThat(DockerPersistentSandboxes.megabytes("1.5GiB")).isEqualTo(1536);
        assertThat(DockerPersistentSandboxes.megabytes("512KiB")).isEqualTo(1);
        assertThat(DockerPersistentSandboxes.megabytes("junk")).isNull();
    }
}
