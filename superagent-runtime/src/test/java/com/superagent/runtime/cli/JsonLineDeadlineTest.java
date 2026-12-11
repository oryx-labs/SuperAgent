package com.superagent.runtime.cli;

import com.superagent.core.chat.*;
import com.superagent.core.process.StagedFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.*;
import static org.assertj.core.api.Assertions.assertThat;

class JsonLineDeadlineTest {
    @Test
    void aSilentProcessIsStoppedAtTheDeadline(@TempDir Path dir) {
        JsonLineCliRunner runner = new JsonLineCliRunner("/bin/sh", 1) {
            @Override public AgentType type() { return AgentType.DEEPSEEK; }
            @Override protected List<String> buildCommand(AgentRunRequest r, String id, List<StagedFile> staged) {
                return List.of("/bin/sh", "-c", "sleep 20");
            }
            @Override protected Map<String, String> environment(AgentRunRequest r) { return Map.of(); }
            @Override protected LineParser newParser() { return line -> List.of(); }
        };
        var events = new ArrayList<AgentEvent>();
        long start = System.nanoTime();
        runner.run(new AgentRunRequest("s", null, dir.toString(), "hello", null, List.of(), false, null, null)
                        .withCredential(new RunCredential("test", null, "test-key", false)),
                events::add, new Cancellation());
        assertThat(java.time.Duration.ofNanos(System.nanoTime() - start)).isLessThan(java.time.Duration.ofSeconds(8));
        assertThat(events).filteredOn(e -> e.type() == AgentEventType.ERROR)
                .singleElement().satisfies(e -> assertThat(e.payload()).contains("timed out"));
    }
}
