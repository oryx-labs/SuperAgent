package com.superagent.worker.hub;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The bound a chat may write on an employee's computer: their allowed directories, never the Worker's workspaces. */
class ChatWriteBoundTest {

    @Test
    void theWorkersWorkspacesRootIsNeverAWritableDirectory() {
        // Under it are every other conversation's and task's workspaces on that computer.
        assertThat(WorkspacePlacement.inWorkspaces("/home/ada/.lw/workspaces", "/home/ada/.lw/workspaces")).isTrue();
        assertThat(WorkspacePlacement.inWorkspaces("C:\\Users\\ada\\lw\\workspaces", "c:/users/ada/lw/workspaces/")).isTrue();
        // Started with --data-dir ./data: the root comes relative, the allowed directory absolute.
        assertThat(WorkspacePlacement.inWorkspaces("C:\\Users\\ada\\lw\\data\\workspaces", "./data/workspaces")).isTrue();
        assertThat(WorkspacePlacement.inWorkspaces("D:\\code\\app", "./data/workspaces")).isFalse();
        assertThat(WorkspacePlacement.inWorkspaces("/home/ada/code", "/home/ada/.lw/workspaces")).isFalse();
        assertThat(WorkspacePlacement.inWorkspaces("/home/ada/code", "")).isFalse();
    }

    @Test
    void aWindowsPathIsWithinADirectoryWhateverTheCaseAndSlashes() {
        assertThat(WorkspacePlacement.within("d:/Code/App", "D:\\code")).isTrue();
        assertThat(WorkspacePlacement.within("D:\\code\\app\\", "D:\\code\\app")).isTrue();
        assertThat(WorkspacePlacement.within("D:\\code-old\\app", "D:\\code")).isFalse();
        assertThat(WorkspacePlacement.within("/home/ada/Code", "/home/ada/code")).as("elsewhere case counts").isFalse();
    }
}
