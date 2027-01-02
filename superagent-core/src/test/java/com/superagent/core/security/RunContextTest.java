package com.superagent.core.security;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class RunContextTest {

    private static RunContext scoped(String... scope) {
        return new RunContext("c1", "ada", RunContext.CREDENTIAL_COMPANY, null, null, null, null, Set.of(scope));
    }

    @Test
    void aToolGroupPrefixAllowsItsTools() {
        // A chat turn's grant lists tool groups as "inbox_", "file_": the scope must let their tools through.
        RunContext ctx = scoped("inbox_", "file_", "start_task");
        assertThat(ctx.allows("inbox_search")).isTrue();
        assertThat(ctx.allows("file_read")).isTrue();
        assertThat(ctx.allows("start_task")).isTrue();
        assertThat(ctx.allows("todo_list")).isFalse();
        assertThat(ctx.allows("start_task_now")).isFalse();
    }

    @Test
    void aServerNameStillStopsAtItsDelimiter() {
        RunContext ctx = scoped("mcp__server");
        assertThat(ctx.allows("mcp__server__tool")).isTrue();
        assertThat(ctx.allows("mcp__server2__tool")).isFalse();
        assertThat(scoped("mcp__server__").allows("mcp__server__tool")).isTrue();
    }

    @Test
    void noScopeAllowsNothing() {
        RunContext ctx = new RunContext("c1", "ada", RunContext.CREDENTIAL_COMPANY, null, null, null, null, null);
        assertThat(ctx.allows("inbox_search")).isFalse();
        assertThat(scoped("*").allows("anything")).isTrue();
    }
}
