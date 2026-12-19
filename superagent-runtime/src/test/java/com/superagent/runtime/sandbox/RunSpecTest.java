package com.superagent.runtime.sandbox;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** A warm container's run spec survives what a prompt or an env value may hold: newlines, tabs, unicode. */
class RunSpecTest {

    @Test
    void workdirCommandAndEnvironmentGoThroughUnchanged() {
        Path dir = Path.of("/workspaces/acme/张伟/tasks/t 1");
        List<String> argv = List.of("/usr/bin/claude", "-p", "第一行\n第二行\twith tab");
        Map<String, String> env = new LinkedHashMap<>();
        env.put("ANTHROPIC_API_KEY", "sk-secret");
        env.put("MULTI", "a\nb\tc");

        RunSpec spec = RunSpec.parse(RunSpec.encode(dir, argv, env));

        assertThat(spec.workdir).isEqualTo(dir);
        assertThat(spec.argv).containsExactlyElementsOf(argv);
        assertThat(spec.env).containsAllEntriesOf(env).hasSize(2);
    }
}
