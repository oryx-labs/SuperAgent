package com.superagent.worker.hub;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Whether a repository path on an employee's computer lies in a directory they allow, as Windows compares paths. */
class AllowedDirPathTest {

    @Test
    void aWindowsPathIsWithinADirectoryWhateverTheCaseAndSlashes() {
        assertThat(WorkspacePlacement.within("d:/Code/App", "D:\\code")).isTrue();
        assertThat(WorkspacePlacement.within("D:\\code\\app\\", "D:\\code\\app")).isTrue();
        assertThat(WorkspacePlacement.within("D:\\code-old\\app", "D:\\code")).isFalse();
        assertThat(WorkspacePlacement.within("/home/ada/Code", "/home/ada/code")).as("elsewhere case counts").isFalse();
    }
}
