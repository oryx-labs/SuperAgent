package com.superagent.runtime.sandbox;

import com.superagent.core.worker.IsolationLevel;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * The flags a CLI takes to turn off its own approvals (M7). They are only honoured when the run is actually held by a
 * container-grade boundary (docker / gvisor / microvm) and the egress proxy is closed; under bwrap or with an open
 * egress the flags are taken out again, so the CLI keeps its own approvals.
 */
public final class SkipPermissions {

    private static final Set<String> FLAGS = Set.of("--dangerously-skip-permissions",
            "--dangerously-bypass-approvals-and-sandbox", "--yolo", "--always-approve", "-y");

    private SkipPermissions() {
    }

    /** Whether {@code isolation} is a container-grade boundary, the one a run without CLI approvals needs. */
    public static boolean strong(String isolation) {
        return IsolationLevel.rank(isolation) >= IsolationLevel.rank(IsolationLevel.DOCKER);
    }

    /** {@code argv} without the flags that turn off a CLI's approvals ({@code --approval-mode yolo} as a pair). */
    public static List<String> strip(List<String> argv) {
        List<String> out = new ArrayList<>(argv.size());
        for (int i = 0; i < argv.size(); i++) {
            String a = argv.get(i);
            if (FLAGS.contains(a)) {
                continue;
            }
            if ("--approval-mode".equals(a) && i + 1 < argv.size() && "yolo".equals(argv.get(i + 1))) {
                i++;
                continue;
            }
            out.add(a);
        }
        return out;
    }
}
