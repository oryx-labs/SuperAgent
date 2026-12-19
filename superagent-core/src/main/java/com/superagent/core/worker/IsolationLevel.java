package com.superagent.core.worker;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * How strongly a run is kept apart from the Worker's own system and other companies' runs, weakest to strongest:
 * {@code none} (a plain process), {@code bwrap}, {@code docker}, {@code gvisor}, {@code microvm}. A Worker reports the
 * ones it can actually run; the operator says which one it should use; a company may require at least one.
 */
public final class IsolationLevel {

    public static final String NONE = "none";
    public static final String BWRAP = "bwrap";
    public static final String DOCKER = "docker";
    public static final String GVISOR = "gvisor";
    public static final String MICROVM = "microvm";

    /** Weakest to strongest: a higher rank is a stronger boundary. */
    public static final List<String> ALL = List.of(NONE, BWRAP, DOCKER, GVISOR, MICROVM);
    /** Strong enough for runs of different companies to share one Worker. */
    public static final Set<String> MIXES = Set.of(GVISOR, MICROVM);

    private IsolationLevel() {
    }

    /** A stored or reported level, lower-cased; null when blank or not one of {@link #ALL}. */
    public static String of(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String v = raw.strip().toLowerCase(Locale.ROOT);
        return ALL.contains(v) ? v : null;
    }

    /** Strength: {@code none} 0 … {@code microvm} 4; -1 for anything unknown. */
    public static int rank(String level) {
        String v = of(level);
        return v == null ? -1 : ALL.indexOf(v);
    }

    /** Whether {@code level} is at least as strong as {@code min}; no minimum (null/blank) always holds. */
    public static boolean atLeast(String level, String min) {
        String m = of(min);
        if (m == null) {
            return true;
        }
        int r = rank(level);
        return r >= 0 && r >= ALL.indexOf(m);
    }

    /** Whether different companies' runs may share a Worker running this level. */
    public static boolean mixes(String level) {
        String v = of(level);
        return v != null && MIXES.contains(v);
    }

    /** Throws for a value that isn't a known level (null/blank: pass {@code allowNone}); returns it lower-cased. */
    public static String check(String raw, boolean allowNone) {
        if (raw == null || raw.isBlank()) {
            if (allowNone) {
                return null;
            }
            throw new IllegalArgumentException("隔离级别只能是 " + String.join(" / ", ALL));
        }
        String v = of(raw);
        if (v == null) {
            throw new IllegalArgumentException("隔离级别只能是 " + String.join(" / ", ALL) + "：" + raw);
        }
        return v;
    }
}
