package com.superagent.core.sandbox;

import java.time.LocalDate;
import java.util.List;

/** Daily sandbox usage; see {@link SandboxUsage}. */
public interface SandboxUsageStore {

    /** Adds to the day's totals for this sandbox (running seconds and disk; the larger disk value is kept). */
    void add(String sandboxId, LocalDate day, long runningSeconds, long diskMb, java.time.Instant at);

    List<SandboxUsage> list(String sandboxId);

    List<SandboxUsage> listByDay(LocalDate day);
}
