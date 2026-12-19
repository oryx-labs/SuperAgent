package com.superagent.worker;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The workspace disk soft cap: per employee, refused over it, nothing deleted, a cleanup passes at once. */
class WorkspaceCapTest {

    @TempDir
    Path workspaces;

    private static void put(Path dir, String name, int bytes) throws Exception {
        Files.createDirectories(dir);
        Files.write(dir.resolve(name), new byte[bytes]);
    }

    @Test
    void anOverCapOwnerGetsNoNewRunUntilSomeSpaceIsFreed() throws Exception {
        Path chat = workspaces.resolve("acme/u-1/chats/c1");
        put(chat, "a.bin", 600);
        put(workspaces.resolve("acme/u-2/chats/c1"), "b.bin", 600); // another employee: not counted against u-1
        Path scratch = workspaces.resolve("acme/scratch/mem-1");
        put(scratch, "out.txt", 600); // the platform's scratch: no owner
        WorkspaceCap cap = new WorkspaceCap(1000);

        assertThatCode(() -> cap.check(workspaces, chat)).doesNotThrowAnyException();
        put(chat, "b.bin", 600); // now 1200 bytes over the 1000-byte cap
        assertThatThrownBy(() -> cap.check(workspaces, chat))
                .hasMessageContaining("acme/u-1").hasMessageContaining("disk quota");
        assertThat(chat.resolve("a.bin")).as("nothing is deleted").exists();
        assertThatThrownBy(() -> cap.check(workspaces, workspaces.resolve("acme/u-1/tasks/t1")))
                .as("every run of theirs counts against the same owner").hasMessageContaining("acme/u-1");

        Files.delete(chat.resolve("b.bin")); // freed at once: the next run measures again
        assertThatCode(() -> cap.check(workspaces, chat)).doesNotThrowAnyException();
        assertThatCode(() -> cap.check(workspaces, scratch)).doesNotThrowAnyException();
        assertThatCode(() -> cap.check(workspaces, Path.of("/tmp/elsewhere"))).doesNotThrowAnyException();
    }

    @Test
    void zeroTurnsTheCapOffAndBadValuesFallBackToTheDefault() throws Exception {
        Path chat = workspaces.resolve("acme/u-1/chats/c1");
        put(chat, "big.bin", 100);

        assertThat(WorkspaceCap.fromEnv("0").capBytes()).isZero();
        assertThatCode(() -> WorkspaceCap.fromEnv("0").check(workspaces, chat)).doesNotThrowAnyException();
        assertThat(WorkspaceCap.fromEnv("").capBytes()).isEqualTo(5L * 1024 * 1024 * 1024);
        assertThat(WorkspaceCap.fromEnv("nonsense").capBytes()).isEqualTo(5L * 1024 * 1024 * 1024);
        assertThat(WorkspaceCap.fromEnv("12").capBytes()).isEqualTo(12L * 1024 * 1024);
    }
}
