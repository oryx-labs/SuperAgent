package com.superagent.plugin.api;

/**
 * How a failure reads in the task page: a reason for the error line, and the detail for the run log. An exception
 * with no message (a {@code NullPointerException}) still says what it was and where it was thrown.
 */
public final class Failures {

    private static final int MAX_FRAMES = 12;

    private Failures() {
    }

    /** One line: the message when there is one; else the exception's type and its top frame from this code. */
    public static String describe(Throwable e) {
        if (e == null) {
            return "未知错误";
        }
        String msg = e.getMessage();
        if (msg != null && !msg.isBlank()) {
            String line = msg.strip().lines().findFirst().orElse(msg.strip());
            String cause = e.getCause() == null || e.getCause() == e ? null : describe(e.getCause());
            return cause == null || line.contains(cause) ? line : line + "（由 " + cause + " 引起）";
        }
        StringBuilder sb = new StringBuilder(e.getClass().getSimpleName());
        StackTraceElement top = topFrame(e);
        if (top != null) {
            sb.append(" at ").append(top.getClassName()).append('.').append(top.getMethodName()).append('(')
                    .append(top.getFileName() == null ? "?" : top.getFileName()).append(':')
                    .append(top.getLineNumber()).append(')');
        }
        Throwable cause = e.getCause() == null || e.getCause() == e ? null : e.getCause();
        if (cause != null) {
            sb.append(" ← ").append(describe(cause));
        }
        return sb.toString();
    }

    /** Several lines for the run log: the exception chain and the first frames of each. */
    public static String detail(Throwable e) {
        if (e == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        Throwable t = e;
        for (int depth = 0; t != null && depth < 4; depth++) {
            if (depth > 0) {
                sb.append("Caused by: ");
            }
            sb.append(t.getClass().getName());
            if (t.getMessage() != null) {
                sb.append(": ").append(t.getMessage());
            }
            sb.append('\n');
            StackTraceElement[] frames = t.getStackTrace();
            int shown = Math.min(frames.length, MAX_FRAMES);
            for (int i = 0; i < shown; i++) {
                sb.append("    at ").append(frames[i]).append('\n');
            }
            if (frames.length > shown) {
                sb.append("    ... ").append(frames.length - shown).append(" more\n");
            }
            t = t.getCause() == t ? null : t.getCause();
        }
        return sb.toString().stripTrailing();
    }

    /** The first frame in this project's own code, else just the first one. */
    private static StackTraceElement topFrame(Throwable e) {
        StackTraceElement[] frames = e.getStackTrace();
        if (frames.length == 0) {
            return null;
        }
        for (StackTraceElement f : frames) {
            if (f.getClassName().startsWith("com.superagent.")) {
                return f;
            }
        }
        return frames[0];
    }
}
