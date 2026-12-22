package com.superagent.api.settings;

/**
 * The company's settings for persistent sandboxes (one per employee, one per project, used at strong isolation
 * levels): {@code idleStopMinutes} — a running sandbox is stopped after this many minutes without use (0: never);
 * {@code autoDestroy} — whether a sandbox unused for {@code destroyAfterDays} days is removed; {@code cpus},
 * {@code memoryMb} and {@code diskGb} — each sandbox's limits; {@code maxRuns} — how many runs one sandbox takes at
 * once; {@code costPerHour} — the price charged per running hour.
 */
public record SandboxSettingsDto(int idleStopMinutes, boolean autoDestroy, int destroyAfterDays, double cpus,
                                 int memoryMb, int diskGb, int maxRuns, double costPerHour) {
}
