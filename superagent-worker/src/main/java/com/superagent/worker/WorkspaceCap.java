package com.superagent.worker;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.stream.Stream;

/**
 * The workspace disk soft cap (v0.4 §16): one employee's workspaces ({@code <workspaces>/<company>/<user>}) may grow
 * to the cap — 5 GB by default, {@code SUPERAGENT_WORKSPACE_QUOTA_MB} replaces it, 0 turns it off. A new run there is
 * refused with a message when theirs is over it; nothing already there is deleted. The size is measured by walking the
 * directory when a run starts, so a cleanup is noticed on the next run.
 */
final class WorkspaceCap {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceCap.class);

    static final long DEFAULT_BYTES = 5L * 1024 * 1024 * 1024;
    static final String ENV = "SUPERAGENT_WORKSPACE_QUOTA_MB";

    private final long capBytes;

    WorkspaceCap(long capBytes) {
        this.capBytes = capBytes;
    }

    /** From {@code SUPERAGENT_WORKSPACE_QUOTA_MB} in MB: blank is the 5 GB default, 0 no cap. */
    static WorkspaceCap fromEnv(String raw) {
        if (raw == null || raw.isBlank()) {
            return new WorkspaceCap(DEFAULT_BYTES);
        }
        try {
            long mb = Long.parseLong(raw.strip());
            return new WorkspaceCap(Math.max(0, mb) * 1024L * 1024L);
        } catch (NumberFormatException e) {
            log.warn("{}={} is not a number of MB: keeping the {} MB default", ENV, raw, DEFAULT_BYTES >> 20);
            return new WorkspaceCap(DEFAULT_BYTES);
        }
    }

    long capBytes() {
        return capBytes;
    }

    /**
     * The owner's directory a run works in: {@code <workspaces>/<company>/<user>}. Null outside the workspaces, for a
     * path not yet resolved ({@code ${…}}), or in a company-level area that isn't an employee's (scratch, code, …).
     */
    static Path ownerDir(Path workspaces, Path workdir) {
        if (workspaces == null || workdir == null || workdir.toString().startsWith("${")) {
            return null;
        }
        Path root = workspaces.toAbsolutePath().normalize();
        Path dir = workdir.toAbsolutePath().normalize();
        if (!dir.startsWith(root) || dir.equals(root)) {
            return null;
        }
        Path rel = root.relativize(dir);
        if (rel.getNameCount() < 2) {
            return null;
        }
        String company = rel.getName(0).toString();
        String user = rel.getName(1).toString();
        if (ScratchSweeper.NOT_EMPLOYEES.contains(company) || ScratchSweeper.NOT_EMPLOYEES.contains(user)) {
            return null;
        }
        return root.resolve(company).resolve(user);
    }

    /** Refuses the run when the workspace owner's directory is over the cap. */
    void check(Path workspaces, Path workdir) throws IOException {
        if (capBytes <= 0) {
            return;
        }
        Path owner = ownerDir(workspaces, workdir);
        if (owner == null) {
            return;
        }
        long bytes = walk(owner);
        if (bytes > capBytes) {
            String who = workspaces.toAbsolutePath().normalize().relativize(owner).toString().replace('\\', '/');
            throw new IOException("workspace " + who + " is over its disk quota (" + gb(bytes) + " GB of "
                    + gb(capBytes) + " GB): delete files or wait for idle workspaces to be swept");
        }
    }

    private static long walk(Path dir) {
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
            return 0;
        }
        long[] total = {0};
        try (Stream<Path> all = Files.walk(dir)) {
            all.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)).forEach(p -> {
                try {
                    total[0] += Files.size(p);
                } catch (IOException e) {
                    // gone while it was walked: not counted
                }
            });
        } catch (IOException | java.io.UncheckedIOException e) {
            return 0; // unreadable now: don't refuse a run over a size we couldn't measure
        }
        return total[0];
    }

    private static String gb(long bytes) {
        double gb = (double) bytes / (1024 * 1024 * 1024);
        return gb >= 10 ? String.format("%.0f", gb) : String.format("%.2f", gb);
    }
}
