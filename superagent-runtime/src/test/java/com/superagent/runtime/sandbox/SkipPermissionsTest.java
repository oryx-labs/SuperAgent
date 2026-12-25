package com.superagent.runtime.sandbox;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SkipPermissionsTest {

    @Test
    void onlyAContainerGradeBoundaryCountsAsStrong() {
        assertThat(SkipPermissions.strong("docker")).isTrue();
        assertThat(SkipPermissions.strong("gvisor")).isTrue();
        assertThat(SkipPermissions.strong("microvm")).isTrue();
        assertThat(SkipPermissions.strong("bwrap")).isFalse();
        assertThat(SkipPermissions.strong("none")).isFalse();
        assertThat(SkipPermissions.strong(null)).isFalse();
    }

    @Test
    void stripsTheFlagsThatTurnOffACliApprovals() {
        assertThat(SkipPermissions.strip(List.of("claude", "--dangerously-skip-permissions", "-p", "hi")))
                .containsExactly("claude", "-p", "hi");
        assertThat(SkipPermissions.strip(List.of("codex", "--dangerously-bypass-approvals-and-sandbox", "exec")))
                .containsExactly("codex", "exec");
        assertThat(SkipPermissions.strip(List.of("gemini", "--approval-mode", "yolo", "-m", "m")))
                .containsExactly("gemini", "-m", "m");
        assertThat(SkipPermissions.strip(List.of("gemini", "--approval-mode", "auto_edit")))
                .containsExactly("gemini", "--approval-mode", "auto_edit");
        assertThat(SkipPermissions.strip(List.of("codebuddy", "-y", "-p", "x"))).containsExactly("codebuddy", "-p", "x");
    }
}
