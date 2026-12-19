package com.superagent.runtime.sandbox;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

/**
 * Entry of a run in a warm container: the container was created ahead and started for this run. It reads the run's
 * working directory, command and environment from {@code <slot>/spec} (written by the Worker just before start; deleted
 * here at once), starts the relay for the Worker's own ports ({@link RunRelay}), then runs the command with the
 * container's own stdin and output and exits with its code.
 *
 * <p>Copied into a container as one class file, with {@link RunSpec} and {@link RunRelay}: JDK classes only, no nested
 * classes, nothing printed to stdout (the run's own output).
 *
 * <p>{@code RunEntry <slot dir> <bridge socket> <port,port,...>}
 */
public final class RunEntry {

    private RunEntry() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 3) {
            System.err.println("usage: RunEntry <slot dir> <bridge socket> <port,...>");
            System.exit(2);
        }
        Path specFile = Path.of(args[0]).resolve("spec");
        RunSpec spec;
        try {
            spec = RunSpec.parse(Files.readString(specFile, StandardCharsets.UTF_8));
            Files.deleteIfExists(specFile);
        } catch (IOException | RuntimeException e) {
            System.err.println("no run spec in " + args[0] + ": " + e.getMessage());
            System.exit(2);
            return;
        }
        if (spec.argv.isEmpty()) {
            System.err.println("run spec names no command");
            System.exit(2);
        }
        RunRelay.listen(args[1], args[2]);
        ProcessBuilder pb = new ProcessBuilder(spec.argv).inheritIO();
        if (spec.workdir != null) {
            pb.directory(spec.workdir.toFile());
        }
        pb.environment().clear();
        pb.environment().putAll(spec.env);
        Process run = pb.start();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            run.destroy();
            try {
                run.waitFor(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            run.destroyForcibly();
        }));
        System.exit(run.waitFor());
    }
}
