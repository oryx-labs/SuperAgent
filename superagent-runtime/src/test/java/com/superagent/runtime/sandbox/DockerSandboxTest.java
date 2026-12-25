package com.superagent.runtime.sandbox;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * A run in its own container: the same view as under bubblewrap, secrets by name only, no network but the Worker's own
 * ports it was given, gone when it's killed.
 */
class DockerSandboxTest {

    @Test
    void theRunsViewBecomesVolumesAndItsEnvironmentGoesByNameOnly(@TempDir Path tmp) throws Exception {
        Path ws = Files.createDirectories(tmp.resolve("ws"));
        Path data = tmp.resolve("w-1");
        DockerSandbox box = new DockerSandbox("/usr/bin/docker", data, "1000:1000", Map.of());
        Map<String, String> env = Map.of("PATH", "/usr/bin", "ANTHROPIC_API_KEY", "sk-secret", "DOCKER_HOST", "unix:///x",
                "TMPDIR", "/var/tmp");

        List<String> args = box.command("superagent-run-1", List.of("/usr/bin/claude", "-p", "hi"), env, ws,
                List.of(tmp.resolve("gone").toString()), null, data.resolve("sandbox"));

        assertThat(args).containsSequence("/usr/bin/docker", "run", "--rm", "-i", "--init", "--name", "superagent-run-1");
        assertThat(args).containsSequence("--label", DockerSandbox.OWNER + "=" + data).containsSequence("--network", "none").containsSequence("--user", "1000:1000")
                .contains("--cap-drop", "no-new-privileges").containsSequence("-w", ws.toString());
        assertThat(args).containsSequence("-v", ws + ":" + ws).containsSequence("-v", "/usr:/usr:ro");
        // cgroups limits: cores, memory with no swap, processes, open files, /tmp size.
        assertThat(args).containsSequence("--cpus", "2").containsSequence("--memory", "2048m")
                .containsSequence("--memory-swap", "2048m").containsSequence("--pids-limit", "512")
                .containsSequence("--ulimit", "nofile=4096:4096").containsSequence("--tmpfs", "/tmp:size=512m");
        assertThat(args).noneMatch(a -> a.contains("sk-secret") || a.contains("gone") || a.startsWith("/nix"));
        assertThat(args).containsSequence("-e", "ANTHROPIC_API_KEY").containsSequence("-e", "PATH")
                .doesNotContain("DOCKER_HOST").containsSequence("-e", "TMPDIR=/tmp");
        assertThat(args.subList(args.indexOf(DockerSandbox.IMAGE), args.size()))
                .containsExactly(DockerSandbox.IMAGE, "/usr/bin/claude", "-p", "hi");
        assertThat(args.stream().filter(a -> a.endsWith(":" + ws))).hasSize(1); // one mount per target

        // With the Worker's services up, the relay starts first: the Worker's sandbox directory and JVM are mounted.
        Files.createDirectories(data.resolve("sandbox"));
        String jdk = System.getProperty("java.home");
        List<String> relayed = box.command("superagent-run-2", List.of("/usr/bin/claude"), env, ws, List.of(),
                new Sandbox.Egress("http://127.0.0.1:7001", java.util.Set.of(7001, 7003, 7002)), data.resolve("sandbox"));
        assertThat(relayed).containsSequence("-v", data.resolve("sandbox") + ":" + DockerSandbox.INSIDE + ":ro")
                .containsSequence("-v", jdk + ":" + jdk + ":ro").containsSequence("--network", "none");
        assertThat(relayed.subList(relayed.indexOf(DockerSandbox.IMAGE) + 1, relayed.size())).startsWith(jdk + "/bin/java")
                .containsSequence(RunRelay.class.getName(), DockerSandbox.INSIDE + "/bridge.sock", "7001,7002,7003", "--",
                        "/usr/bin/claude");
    }

    /** gVisor: the same container, image and mounts, run by Docker's runsc runtime instead of runC. */
    @Test
    void gvisorIsTheSameContainerWithTheRunscRuntime(@TempDir Path tmp) throws Exception {
        Path ws = Files.createDirectories(tmp.resolve("ws"));
        Path data = tmp.resolve("w-1");
        DockerSandbox box = new DockerSandbox("/usr/bin/docker", data, "1000:1000", Map.of(), "gvisor", "runsc");

        List<String> args = box.command("superagent-run-g", List.of("/usr/bin/claude", "-p", "hi"), Map.of(), ws,
                List.of(), null, data.resolve("sandbox"));

        assertThat(box.isolation()).isEqualTo("gvisor");
        assertThat(args).containsSequence("--runtime", "runsc").containsSequence("--network", "none")
                .containsSequence("/usr/bin/docker", "run", "--rm", "-i", "--init", "--name", "superagent-run-g");
        // Docker's own default (runC) has no runtime flag.
        List<String> plain = new DockerSandbox("/usr/bin/docker", data, "1000:1000", Map.of())
                .command("superagent-run-d", List.of("/usr/bin/claude"), Map.of(), ws, List.of(), null, data.resolve("sandbox"));
        assertThat(plain).doesNotContain("--runtime");

        // microVM: the same container run by Kata (a microVM per run).
        DockerSandbox vm = new DockerSandbox("/usr/bin/docker", data, "1000:1000", Map.of(), "microvm", "kata");
        assertThat(vm.isolation()).isEqualTo("microvm");
        assertThat(vm.command("superagent-run-m", List.of("/usr/bin/claude"), Map.of(), ws, List.of(), null, data.resolve("sandbox")))
                .containsSequence("--runtime", "kata").containsSequence("--network", "none");
    }

    /**
     * Warm pool: after a cold run one container is made ahead for the next run of the same shape (same mounts,
     * working directory, runtime); that run starts it with {@code docker start} instead of {@code docker run}, its
     * command and environment going through the slot's spec rather than the command line.
     */
    @Test
    void aContainerMadeAheadIsStartedForTheNextRunOfTheSameShape(@TempDir Path tmp) throws Exception {
        Path data = Files.createTempDirectory(Path.of("/tmp"), "sa-warm-");
        Path log = Files.createTempFile(Path.of("/tmp"), "sa-warm-log-", ".txt");
        Path fake = Path.of("/tmp", "sa-warm-docker-" + UUID.randomUUID() + ".sh");
        try {
            Files.writeString(fake, "#!/bin/sh\nprintf '%s\\n' \"$*\" >> '" + log + "'\n"
                    + "case \"$1\" in\n  container) echo created ;;\n  start) echo warm-started ;;\nesac\nexit 0\n");
            fake.toFile().setExecutable(true);
            Path ws = Files.createDirectories(tmp.resolve("ws"));
            DockerSandbox box = new DockerSandbox(fake.toString(), data, "1000:1000", Map.of());
            box.egress(new Sandbox.Egress("http://127.0.0.1:7001", java.util.Set.of(7001)));
            Map<String, String> env = Map.of("PATH", "/usr/bin", "ANTHROPIC_API_KEY", "sk-secret");

            ProcessBuilder first = new ProcessBuilder("/usr/bin/claude", "-p", "first");
            first.environment().clear();
            first.environment().putAll(env);
            box.confine(first, ws, List.of()).run();
            assertThat(first.command()).startsWith(fake.toString(), "run");
            // Ready means in the pool, which is after its docker create returned: the line in the log comes earlier.
            assertThat(waitFor(() -> box.warmReady() > 0, Duration.ofSeconds(15))).as("one container made ahead").isTrue();

            ProcessBuilder second = new ProcessBuilder("/usr/bin/claude", "-p", "second");
            second.environment().clear();
            second.environment().putAll(env);
            Runnable stop = box.confine(second, ws, List.of());

            assertThat(second.command()).startsWith(fake.toString(), "start", "-a", "-i");
            assertThat(second.command().get(4)).startsWith(DockerSandbox.WARM_PREFIX);
            assertThat(second.command()).noneMatch(a -> a.contains("sk-secret") || a.contains("second"));
            assertThat(second.environment()).isEmpty(); // the docker client's own, not the run's

            String created = Files.readAllLines(log).stream().filter(l -> l.startsWith("create ")).findFirst().orElseThrow();
            assertThat(created).contains("--rm -i --init", "--network none", "-v " + ws + ":" + ws,
                    "-v " + data.toAbsolutePath().normalize().resolve("sandbox") + ":" + DockerSandbox.INSIDE + ":ro",
                    RunEntry.class.getName(), DockerSandbox.SLOT).doesNotContain("ANTHROPIC_API_KEY", "second");

            try (var slots = Files.list(data.resolve("warm"))) {
                Path spec = slots.filter(d -> Files.isRegularFile(d.resolve("spec"))).findFirst().orElseThrow()
                        .resolve("spec");
                RunSpec written = RunSpec.parse(Files.readString(spec));
                assertThat(written.argv).containsExactly("/usr/bin/claude", "-p", "second");
                assertThat(written.env).containsEntry("ANTHROPIC_API_KEY", "sk-secret");
            }
            stop.run();
        } finally {
            try {
                com.superagent.runtime.cli.CliHomes.deleteTree(data);
            } catch (Exception ignored) {
                // a background warm create may still be touching it
            }
            Files.deleteIfExists(log);
            Files.deleteIfExists(fake);
        }
    }

    @Test
    void aRealRunSeesItsWorkspaceWritesAsTheWorkerAndIsGoneWhenKilled(@TempDir Path tmp) throws Exception {
        DockerSandbox box;
        Path data = tmp.resolve("worker-" + UUID.randomUUID().toString().substring(0, 8));
        try {
            box = DockerSandbox.start(data);
        } catch (IllegalStateException e) {
            assumeTrue(false, "Docker isn't usable here: " + e.getMessage());
            return;
        }
        Path ws = Files.createDirectories(tmp.resolve("ws"));
        Files.writeString(Files.createDirectories(tmp.resolve("other")).resolve("secret.txt"), "not yours");
        // Two of "the Worker's own services" on loopback; the run is given one of them.
        HttpServer given = serving("from-the-worker"), notGiven = serving("not-for-runs");
        int port = given.getAddress().getPort(), other = notGiven.getAddress().getPort();
        box.egress(new Sandbox.Egress("http://127.0.0.1:" + port, java.util.Set.of(port)));
        ProcessBuilder pb = new ProcessBuilder("/usr/bin/bash", "-c",
                "echo made > out.txt; echo \"key=$RUN_KEY proxy=$HTTPS_PROXY\"; ls " + tmp.resolve("other") + " 2>&1 | head -1; "
                        + "curl -s -m 5 http://127.0.0.1:" + port + "/; echo; curl -s -m 5 http://127.0.0.1:" + other
                        + "/ || echo other-unreachable; curl -s -m 5 --noproxy '*' http://1.1.1.1/ || echo no-network; id -u")
                .redirectErrorStream(true);
        pb.environment().clear();
        pb.environment().putAll(Map.of("PATH", "/usr/bin:/bin", "RUN_KEY", "k-123"));
        box.confine(pb, ws, List.of());
        Process p = pb.start();
        p.getOutputStream().close();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(p.waitFor(60, TimeUnit.SECONDS)).isTrue();

        assertThat(out).contains("key=k-123 proxy=http://127.0.0.1:" + port).contains("No such file")
                .doesNotContain("secret.txt").contains("from-the-worker").contains("other-unreachable")
                .doesNotContain("not-for-runs").contains("no-network");
        given.stop(0);
        notGiven.stop(0);
        assertThat(out.strip().lines().reduce((a, b) -> b).orElseThrow())
                .isEqualTo(String.valueOf(Files.getAttribute(Path.of("/proc/self"), "unix:uid")));
        assertThat(Files.readString(ws.resolve("out.txt")).strip()).isEqualTo("made");
        assertThat(Files.getAttribute(ws.resolve("out.txt"), "unix:uid")).isEqualTo(Files.getAttribute(Path.of("/proc/self"), "unix:uid"));

        // Killing the docker client leaves its container running: the run's stop removes it.
        ProcessBuilder slow = new ProcessBuilder("/usr/bin/sleep", "300");
        slow.environment().clear();
        slow.environment().put("PATH", "/usr/bin:/bin");
        Runnable stop = box.confine(slow, ws, List.of());
        String name = slow.command().get(slow.command().indexOf("--name") + 1);
        Process s = slow.start();
        assertThat(waitFor(() -> running(name), Duration.ofSeconds(30))).as("container up").isTrue();
        s.destroyForcibly();
        stop.run();
        assertThat(waitFor(() -> !running(name), Duration.ofSeconds(30))).as("container gone").isTrue();
        // The two runs left a container made ahead each: they go with the rest of this Worker's.
        String owner = data.toAbsolutePath().normalize().toString();
        waitFor(() -> labeledCount(owner) >= 2, Duration.ofSeconds(15));
        removeLabeled(owner);
        assertThat(labeledCount(owner)).isZero();
    }

    private static int labeledCount(String owner) {
        try {
            Process p = new ProcessBuilder("docker", "ps", "-aq", "--filter", "label=" + DockerSandbox.OWNER + "=" + owner)
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            p.waitFor(30, TimeUnit.SECONDS);
            return (int) out.lines().filter(l -> !l.isBlank()).count();
        } catch (Exception e) {
            return 0;
        }
    }

    private static void removeLabeled(String owner) throws Exception {
        Process p = new ProcessBuilder("docker", "ps", "-aq", "--filter", "label=" + DockerSandbox.OWNER + "=" + owner)
                .redirectError(ProcessBuilder.Redirect.DISCARD).start();
        List<String> ids = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).lines()
                .map(String::strip).filter(s -> !s.isEmpty()).toList();
        p.waitFor(30, TimeUnit.SECONDS);
        if (!ids.isEmpty()) {
            List<String> rm = new java.util.ArrayList<>(List.of("docker", "rm", "-f"));
            rm.addAll(ids);
            new ProcessBuilder(rm).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
                    .waitFor(30, TimeUnit.SECONDS);
        }
    }

    private static HttpServer serving(String text) throws java.io.IOException {
        HttpServer s = HttpServer.create(new java.net.InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), 0), 0);
        s.createContext("/", x -> {
            byte[] b = text.getBytes(StandardCharsets.UTF_8);
            x.sendResponseHeaders(200, b.length);
            x.getResponseBody().write(b);
            x.close();
        });
        s.start();
        return s;
    }

    private static boolean running(String name) {
        try {
            Process p = new ProcessBuilder("docker", "ps", "-q", "--filter", "name=" + name).start();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            p.waitFor(30, TimeUnit.SECONDS);
            return !out.isBlank();
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean waitFor(java.util.function.BooleanSupplier ok, Duration within) throws InterruptedException {
        long end = System.nanoTime() + within.toNanos();
        while (System.nanoTime() < end) {
            if (ok.getAsBoolean()) {
                return true;
            }
            Thread.sleep(200);
        }
        return false;
    }
}
