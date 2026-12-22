package com.superagent.core.sandbox;

import java.time.Instant;

/**
 * A persistent sandbox (docs/superagent-runtime-isolation.html §16 "常驻沙箱"): a long-lived isolated environment
 * (Docker container or microVM plus persistent volumes) that belongs to one employee ({@link #KIND_PERSONAL}) or one
 * project ({@link #KIND_PROJECT}). Runs are commands executed inside it ({@code docker exec}), not new containers.
 * {@code key} is the directory its volumes live under on the Worker (kept when it is handed to another owner, so the
 * physical data stays); {@code workerId} is the Worker it lives on (sticky); {@code containerRef} / {@code volumeRef}
 * are what the Worker made there. Only strong isolation ({@code docker} / {@code gvisor} / {@code microvm}) uses
 * sandboxes.
 */
public record Sandbox(String id, String kind, String ownerId, String key, String workerId, String isolation,
                      String status, String containerRef, String volumeRef, Instant lastUsedAt, Instant lastStartedAt,
                      Instant stoppedAt, Instant createdAt, Instant updatedAt) {

    /** An employee's own sandbox: their chats, personal SuperAgent and tasks outside projects. */
    public static final String KIND_PERSONAL = "personal";
    /** A project's sandbox: the project SuperAgent, its command queue and the project's tasks. */
    public static final String KIND_PROJECT = "project";

    /** The record exists; the container has not been made yet (created on first use). */
    public static final String STATUS_PROVISIONING = "provisioning";
    /** The container is running. */
    public static final String STATUS_RUNNING = "running";
    /** The container is stopped; its volumes (work / home) are kept. */
    public static final String STATUS_STOPPED = "stopped";
    /** Its owner is gone (employee deleted, project archived): to be removed once its Worker is back. */
    public static final String STATUS_REMOVING = "removing";

    public boolean personal() {
        return KIND_PERSONAL.equals(kind);
    }

    public Sandbox withStatus(String next, Instant at) {
        return new Sandbox(id, kind, ownerId, key, workerId, isolation, next, containerRef, volumeRef, lastUsedAt,
                STATUS_RUNNING.equals(next) ? at : lastStartedAt, STATUS_STOPPED.equals(next) ? at : stoppedAt,
                createdAt, at);
    }

    public Sandbox withWorker(String workerId, String isolation, String containerRef, String volumeRef, Instant at) {
        return new Sandbox(id, kind, ownerId, key, workerId, isolation, status, containerRef, volumeRef, lastUsedAt,
                lastStartedAt, stoppedAt, createdAt, at);
    }

    /** Records which Worker it lives on and the container and volume the Worker made for it. */
    public Sandbox placed(String workerId, String isolation, String containerRef, String volumeRef, Instant at) {
        return new Sandbox(id, kind, ownerId, key, workerId, isolation, status, containerRef, volumeRef, lastUsedAt,
                lastStartedAt, stoppedAt, createdAt, at);
    }

    /** Hands the sandbox to another owner (another employee or project); the data stays where it is. */
    public Sandbox withOwner(String kind, String ownerId, Instant at) {
        return new Sandbox(id, kind, ownerId, key, workerId, isolation, status, containerRef, volumeRef, lastUsedAt,
                lastStartedAt, stoppedAt, createdAt, at);
    }

    /** Marks it for removal (its Worker was offline when its owner went); the cleanup job removes it. */
    public Sandbox removing(Instant at) {
        return new Sandbox(id, kind, ownerId, key, workerId, isolation, STATUS_REMOVING, containerRef, volumeRef,
                lastUsedAt, lastStartedAt, stoppedAt, createdAt, at);
    }

    public boolean removing() {
        return STATUS_REMOVING.equals(status);
    }

    public Sandbox used(Instant at) {
        return new Sandbox(id, kind, ownerId, key, workerId, isolation, status, containerRef, volumeRef, at, lastStartedAt,
                stoppedAt, createdAt, at);
    }
}
