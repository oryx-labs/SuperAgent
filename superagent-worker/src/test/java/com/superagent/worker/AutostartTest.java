package com.superagent.worker;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.channels.FileLock;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class AutostartTest {

    /** What Windows starts at sign-in: the kept program, the same server and folders, and a log, each part quoted. */
    @Test
    void theSignInCommandIsTheKeptProgramWithWhatThisStartWasGiven(@TempDir Path data) throws Exception {
        WorkerMain.Options o = WorkerMain.options(new String[] {"--data-dir", data.toString(), "--autostart", "ON",
                "--allowed-dirs", "C:\\code;D:\\My Work"}, "https://la.example.com");
        assertThat(o.autostart()).isEqualTo("on");

        var command = Autostart.command(Path.of("C:\\Java\\bin\\javaw.exe"), data.resolve(Autostart.JAR), o);
        assertThat(command).containsSubsequence("-jar", data.resolve(Autostart.JAR).toString(), "--server",
                "https://la.example.com", "--data-dir", data.toString(), "--log-file", data.resolve("worker.log").toString(),
                "--allowed-dirs", "C:\\code;D:\\My Work");
        assertThat(Autostart.commandLine(command)).startsWith("\"C:\\Java\\bin\\javaw.exe\" \"-jar\" ")
                .endsWith("\"--allowed-dirs\" \"C:\\code;D:\\My Work\"");
    }

    /** A folder given with a trailing backslash still ends its part: Windows would otherwise read it as an escaped quote. */
    @Test
    void aTrailingBackslashDoesNotSwallowTheClosingQuote() {
        assertThat(Autostart.commandLine(java.util.List.of("--allowed-dirs", "C:\\work\\code\\")))
                .isEqualTo("\"--allowed-dirs\" \"C:\\work\\code\\\\\"");
    }

    /** The value goes in a .reg file, escaped as regedit reads it: no Windows command line takes its quotes apart. */
    @Test
    void theSignInEntryIsWrittenAsARegistryFile() {
        String reg = Autostart.regFile("\"C:\\Program Files\\javaw.exe\" \"-jar\"");
        assertThat(reg).startsWith("\uFEFFWindows Registry Editor Version 5.00\r\n")
                .contains("[HKEY_CURRENT_USER\\Software\\Microsoft\\Windows\\CurrentVersion\\Run]\r\n")
                .endsWith("\"SuperAgent Worker\"=\"\\\"C:\\\\Program Files\\\\javaw.exe\\\" \\\"-jar\\\"\"\r\n");
    }

    /** A second start on the same data directory stops instead of taking the first one's connection. */
    @Test
    void oneRunsPerDataDirectory(@TempDir Path data) throws Exception {
        FileLock first = Autostart.single(data);
        assertThat(first).isNotNull();
        assertThat(Autostart.single(data)).isNull();
        first.release();
        FileLock again = Autostart.single(data);
        assertThat(again).isNotNull();
        again.release();
    }

    /**
     * A first start waits until the background one registers (its credential kept), however long its CLI checks take
     * before it connects: Qoder's model list alone may take half a minute. Gone before then: not connected.
     */
    @Test
    void theBackgroundStartIsGivenTimeToCheckItsClisBeforeItRegisters(@TempDir Path data) throws Exception {
        assertThat(Autostart.REGISTER_WAIT).isGreaterThan(java.time.Duration.ofSeconds(60));
        Path credential = data.resolve("credential");
        FakeProcess running = new FakeProcess();
        Thread registers = Thread.ofVirtual().start(() -> {
            try {
                Thread.sleep(600);
                java.nio.file.Files.writeString(credential, "cred");
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        assertThat(Autostart.connected(running, credential, false, java.time.Duration.ofSeconds(5))).isTrue();
        registers.join();

        java.nio.file.Files.delete(credential);
        assertThat(Autostart.connected(running, credential, false, java.time.Duration.ofMillis(300)))
                .as("not registered in time").isFalse();
        running.alive = false;
        assertThat(Autostart.connected(running, credential, false, java.time.Duration.ofSeconds(5)))
                .as("exited").isFalse();
    }

    private static final class FakeProcess implements com.superagent.core.process.LaunchedProcess {
        volatile boolean alive = true;
        @Override public java.io.OutputStream stdin() { return java.io.OutputStream.nullOutputStream(); }
        @Override public java.io.InputStream stdout() { return java.io.InputStream.nullInputStream(); }
        @Override public java.io.InputStream stderr() { return java.io.InputStream.nullInputStream(); }
        @Override public boolean waitFor(java.time.Duration timeout) { return !alive; }
        @Override public int waitFor() { return 0; }
        @Override public int exitCode() { return 0; }
        @Override public boolean alive() { return alive; }
        @Override public void terminate(java.time.Duration grace) { alive = false; }
        @Override public void kill() { alive = false; }
        @Override public long pid() { return 1; }
    }
}
