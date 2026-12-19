package com.superagent.runtime.sandbox;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/** The WSL2 driver: bubblewrap inside the distro, Windows paths translated, the run's environment kept in a script. */
class WslSandboxTest {

    @Test
    void windowsPathsBecomeDrivePathsAndProgramsTheirDistroNames() {
        assertThat(WslSandbox.wslPath("C:\\Users\\me\\ws")).isEqualTo("/mnt/c/Users/me/ws");
        assertThat(WslSandbox.wslPath("D:/data/x")).isEqualTo("/mnt/d/data/x");
        assertThat(WslSandbox.wslProgram("C:\\Users\\me\\AppData\\Roaming\\npm\\claude.cmd")).isEqualTo("claude");
        assertThat(WslSandbox.wslProgram("codex.exe")).isEqualTo("codex");
        assertThat(WslSandbox.wslProgram("claude")).isEqualTo("claude");
    }

    @Test
    void aRunIsBubblewrapInsideWslAndItsEnvironmentStaysOffTheCommandLine(@TempDir Path tmp) throws Exception {
        Path data = Files.createTempDirectory(Path.of("/tmp"), "sa-wsl-");
        Path log = Files.createTempFile(Path.of("/tmp"), "sa-wsl-log-", ".txt");
        Path fake = Path.of("/tmp", "sa-wsl-wsl-" + UUID.randomUUID() + ".sh");
        try {
            Files.writeString(fake, "#!/bin/sh\nprintf '%s\\n' \"$*\" >> '" + log + "'\nexit 0\n");
            fake.toFile().setExecutable(true);
            WslSandbox box = new WslSandbox(fake.toString(), "Ubuntu", data);
            box.egress(new Sandbox.Egress("http://127.0.0.1:7001", java.util.Set.of(7001)));

            Path ws = Path.of("C:\\Users\\me\\data\\ws");
            ProcessBuilder pb = new ProcessBuilder("C:\\Users\\me\\AppData\\Roaming\\npm\\claude.cmd", "-p", "hi",
                    "--config", "C:\\Users\\me\\data\\ws\\mcp.json");
            pb.environment().clear();
            pb.environment().putAll(Map.of("HOME", "C:\\Users\\me\\data\\home",
                    "ANTHROPIC_API_KEY", "sk-secret", "PATH", "C:\\Windows\\system32"));
            Runnable stop = box.confine(pb, ws, List.of("C:\\Users\\me\\extra"));

            assertThat(box.isolation()).isEqualTo("bwrap");
            List<String> cmd = pb.command();
            assertThat(cmd).startsWith(fake.toString(), "-d", "Ubuntu", "--", "bwrap", "--die-with-parent",
                    "--new-session", "--unshare-pid");
            assertThat(cmd).containsSequence("--bind", "/mnt/c/Users/me/data/ws", "/mnt/c/Users/me/data/ws")
                    .containsSequence("--bind-try", "/mnt/c/Users/me/extra", "/mnt/c/Users/me/extra")
                    .containsSequence("--bind-try", "/mnt/c/Users/me/data/home", "/mnt/c/Users/me/data/home")
                    .containsSequence("--ro-bind-try", "/usr", "/usr")
                    .containsSequence("--chdir", "/mnt/c/Users/me/data/ws", "--", "sh");
            assertThat(cmd).noneMatch(a -> a.contains("sk-secret") || a.contains("claude.cmd"));
            assertThat(pb.environment()).doesNotContainKey("ANTHROPIC_API_KEY").containsKey("PATH");

            String script;
            try (var slots = Files.list(data.resolve("wsl"))) {
                Path dir = slots.filter(Files::isDirectory).findFirst().orElseThrow();
                script = Files.readString(dir.resolve("run.sh"));
                assertThat(cmd.get(cmd.size() - 1)).isEqualTo(WslSandbox.wslPath(dir.resolve("run.sh")));
                assertThat(Files.getPosixFilePermissions(dir.resolve("run.sh")))
                        .isEqualTo(java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
                assertThat(Files.getPosixFilePermissions(dir))
                        .isEqualTo(java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"));
            }
            assertThat(script)
                    .contains("export ANTHROPIC_API_KEY='sk-secret'")
                    .contains("export HOME='/mnt/c/Users/me/data/home'")
                    .contains("export HTTPS_PROXY='http://127.0.0.1:7001'")
                    .contains("export PATH='/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin'")
                    .contains("$HOME/.local/bin")
                    .contains("echo $$ > '")
                    .endsWith("exec 'claude' '-p' 'hi' '--config' '/mnt/c/Users/me/data/ws/mcp.json'\n");

            stop.run();
            assertThat(Files.readString(log)).contains("-- sh ").contains("stop.sh");
            try (var left = Files.list(data.resolve("wsl"))) {
                assertThat(left.toList()).isEmpty();
            }
        } finally {
            DockerSandbox.deleteTree(data);
            Files.deleteIfExists(log);
            Files.deleteIfExists(fake);
        }
    }

    @Test
    void wslRefusesToStartOffWindows(@TempDir Path tmp) {
        assumeFalse(System.getProperty("os.name", "").toLowerCase().contains("win"), "this is Windows");
        assertThatThrownBy(() -> WslSandbox.start(tmp))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("Windows");
    }
}
