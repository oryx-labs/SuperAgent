package com.superagent.core.observability;

import java.util.function.Supplier;

/**
 * The trace the current thread is working on, so a tool or model call deep in a run can attach itself without every
 * method taking a trace id. Work handed to another thread must carry it: {@link #wrap(String, Runnable)}.
 */
public final class ObsContext {

    private static final ThreadLocal<String> TRACE = new ThreadLocal<>();

    private ObsContext() {
    }

    public static void run(String traceId, Runnable work) {
        String before = TRACE.get();
        if (traceId != null) {
            TRACE.set(traceId);
        }
        try {
            work.run();
        } finally {
            restore(before);
        }
    }

    public static <T> T call(String traceId, Supplier<T> work) {
        String before = TRACE.get();
        if (traceId != null) {
            TRACE.set(traceId);
        }
        try {
            return work.get();
        } finally {
            restore(before);
        }
    }

    /** {@code work} bound to {@code traceId}, for running on another thread. */
    public static Runnable wrap(String traceId, Runnable work) {
        return () -> run(traceId, work);
    }

    /** The current trace, or null outside a run. */
    public static String traceId() {
        return TRACE.get();
    }

    public static void clear() {
        TRACE.remove();
    }

    private static void restore(String before) {
        if (before == null) {
            TRACE.remove();
        } else {
            TRACE.set(before);
        }
    }
}
