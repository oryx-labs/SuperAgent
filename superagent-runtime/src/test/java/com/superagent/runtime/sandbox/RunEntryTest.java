package com.superagent.runtime.sandbox;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** The entry of a warm container: reads its run from the slot, deletes the spec, runs the command and exits with it. */
class RunEntryTest {

    @Test
    void readsTheRunFromItsSlotRunsItWithThatEnvironmentAndDeletesTheSpec(@TempDir Path tmp) throws Exception {
        Path slot = Files.createDirectories(tmp.resolve("slot"));
        Path out = tmp.resolve("out.txt");
        Map<String, String> env = new LinkedHashMap<>();
        env.put("RUN_KEY", "k-123");
        env.put("PATH", "/usr/bin:/bin");
        Files.writeString(slot.resolve("spec"), RunSpec.encode(tmp, List.of("/bin/sh", "-c",
                "echo \"$RUN_KEY\" > '" + out + "'; echo from-run; exit 3"), env), StandardCharsets.UTF_8);

        Path bridge = Path.of("/tmp", "sa-bridge-" + UUID.randomUUID() + ".sock");
        Process p = new ProcessBuilder(System.getProperty("java.home") + "/bin/java", "-cp",
                System.getProperty("java.class.path"), RunEntry.class.getName(), slot.toString(), bridge.toString(), "")
                .redirectErrorStream(true).start();
        String stdout = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(p.waitFor(30, TimeUnit.SECONDS)).isTrue();

        assertThat(stdout.strip()).isEqualTo("from-run");
        assertThat(p.exitValue()).isEqualTo(3);
        assertThat(Files.readString(out).strip()).isEqualTo("k-123");
        assertThat(slot.resolve("spec")).doesNotExist();
    }
}
