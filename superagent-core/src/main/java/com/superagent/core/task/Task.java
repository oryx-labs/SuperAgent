package com.superagent.core.task;

import com.superagent.core.chat.AgentType;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * A document-driven agent run with a lifecycle and delivery. The {@code brief} is
 * the spec the agent must understand, execute, and verify; its execution stream
 * and steering messages are stored under {@link #id()} in the shared agent-run
 * tables, so the detail view replays exactly how the work was produced.
 *
 * <p>{@code spend} accumulates estimated cost; {@code progress} is 0–100.
 * Timestamps are UTC. Mutation goes through the {@code with*} helpers so callers
 * never assemble a half-updated record by hand.
 */
public record Task(
        String id,
        String title,
        String brief,
        TaskSource source,
        String repo,
        String branch,
        String flow,
        TaskStatus status,
        int progress,
        BigDecimal spend,
        String model,
        AgentType agentType,
        String workspaceDir,
        String createdBy,
        String error,
        Instant createdAt,
        Instant startedAt,
        Instant finishedAt,
        Instant updatedAt,
        /** The tier chosen when the admin has turned tiers on (null = the default tier). */
        String tier,
        /** Who runs it: an agent (the default) or a person. */
        AssigneeType assigneeType,
        /** The person, when {@code assigneeType} is USER. */
        String assigneeUserId,
        /** Where the person's side stands; null for agent tasks. */
        HumanTaskState humanState,
        /** A coding task's delivery state; NONE for everything else. */
        MergeState mergeState,
        Instant mergeRequestedAt,
        String mergedBy,
        Instant mergedAt,
        String mergeNote) {

    public Task {
        assigneeType = assigneeType == null ? AssigneeType.AGENT : assigneeType;
        mergeState = mergeState == null ? MergeState.NONE : mergeState;
    }

    /** The shape before assignees and merge state existed: an agent task, nothing to merge yet. */
    public Task(String id, String title, String brief, TaskSource source, String repo, String branch, String flow,
                TaskStatus status, int progress, BigDecimal spend, String model, AgentType agentType, String workspaceDir,
                String createdBy, String error, Instant createdAt, Instant startedAt, Instant finishedAt, Instant updatedAt,
                String tier) {
        this(id, title, brief, source, repo, branch, flow, status, progress, spend, model, agentType, workspaceDir,
                createdBy, error, createdAt, startedAt, finishedAt, updatedAt, tier,
                AssigneeType.AGENT, null, null, MergeState.NONE, null, null, null, null);
    }

    public Task(String id, String title, String brief, TaskSource source, String repo, String branch, String flow,
                TaskStatus status, int progress, BigDecimal spend, String model, AgentType agentType, String workspaceDir,
                String createdBy, String error, Instant createdAt, Instant startedAt, Instant finishedAt, Instant updatedAt) {
        this(id, title, brief, source, repo, branch, flow, status, progress, spend, model, agentType, workspaceDir,
                createdBy, error, createdAt, startedAt, finishedAt, updatedAt, null);
    }

    public Task withTier(String newTier) {
        return new Task(id, title, brief, source, repo, branch, flow, status, progress, spend, model, agentType, workspaceDir,
                createdBy, error, createdAt, startedAt, finishedAt, updatedAt, newTier,
                assigneeType, assigneeUserId, humanState, mergeState, mergeRequestedAt, mergedBy, mergedAt, mergeNote);
    }


    public Task withCreatedBy(String owner) {
        return new Task(id, title, brief, source, repo, branch, flow, status, progress, spend,
                model, agentType, workspaceDir, owner, error, createdAt, startedAt, finishedAt, Instant.now(), tier,
                assigneeType, assigneeUserId, humanState, mergeState, mergeRequestedAt, mergedBy, mergedAt, mergeNote);
    }

    public Task withStatus(TaskStatus newStatus) {
        return new Task(id, title, brief, source, repo, branch, flow, newStatus, progress, spend,
                model, agentType, workspaceDir, createdBy, error, createdAt, startedAt, finishedAt, Instant.now(), tier,
                assigneeType, assigneeUserId, humanState, mergeState, mergeRequestedAt, mergedBy, mergedAt, mergeNote);
    }

    public Task withProgress(int newProgress) {
        return new Task(id, title, brief, source, repo, branch, flow, status, clamp(newProgress), spend,
                model, agentType, workspaceDir, createdBy, error, createdAt, startedAt, finishedAt, Instant.now(), tier,
                assigneeType, assigneeUserId, humanState, mergeState, mergeRequestedAt, mergedBy, mergedAt, mergeNote);
    }

    public Task withSpend(BigDecimal newSpend) {
        return new Task(id, title, brief, source, repo, branch, flow, status, progress, newSpend,
                model, agentType, workspaceDir, createdBy, error, createdAt, startedAt, finishedAt, Instant.now(), tier,
                assigneeType, assigneeUserId, humanState, mergeState, mergeRequestedAt, mergedBy, mergedAt, mergeNote);
    }

    public Task withWorkspaceDir(String newWorkspaceDir) {
        return new Task(id, title, brief, source, repo, branch, flow, status, progress, spend,
                model, agentType, newWorkspaceDir, createdBy, error, createdAt, startedAt, finishedAt, Instant.now(), tier,
                assigneeType, assigneeUserId, humanState, mergeState, mergeRequestedAt, mergedBy, mergedAt, mergeNote);
    }

    public Task started() {
        Instant now = Instant.now();
        return new Task(id, title, brief, source, repo, branch, flow, TaskStatus.RUNNING, progress, spend,
                model, agentType, workspaceDir, createdBy, error, createdAt, now, finishedAt, now, tier,
                assigneeType, assigneeUserId, humanState, mergeState, mergeRequestedAt, mergedBy, mergedAt, mergeNote);
    }

    /** Settles the task at a terminal status, stamping {@code finishedAt} and final progress. */
    public Task finished(TaskStatus terminal, int finalProgress, String errorOrNull) {
        Instant now = Instant.now();
        return new Task(id, title, brief, source, repo, branch, flow, terminal, clamp(finalProgress), spend,
                model, agentType, workspaceDir, createdBy, errorOrNull, createdAt, startedAt, now, now, tier,
                assigneeType, assigneeUserId, humanState, mergeState, mergeRequestedAt, mergedBy, mergedAt, mergeNote);
    }

    /** Runs on another model: back to the queue, from scratch (a new session; another CLI can't resume this one). */
    public Task requeuedOn(String newModel, AgentType newAgentType, String newTier) {
        return new Task(id, title, brief, source, repo, branch, flow, TaskStatus.PENDING, 0, spend,
                newModel, newAgentType, null, createdBy, null, createdAt, null, null, Instant.now(), newTier,
                assigneeType, assigneeUserId, humanState, mergeState, mergeRequestedAt, mergedBy, mergedAt, mergeNote);
    }

    /** The model it will run on, decided before it starts. */
    public Task withModel(String newModel, AgentType newAgentType, String newTier) {
        return new Task(id, title, brief, source, repo, branch, flow, status, progress, spend,
                newModel, newAgentType, workspaceDir, createdBy, error, createdAt, startedAt, finishedAt, Instant.now(), newTier,
                assigneeType, assigneeUserId, humanState, mergeState, mergeRequestedAt, mergedBy, mergedAt, mergeNote);
    }

    public Task withTitle(String newTitle) {
        return new Task(id, newTitle, brief, source, repo, branch, flow, status, progress, spend,
                model, agentType, workspaceDir, createdBy, error, createdAt, startedAt, finishedAt, Instant.now(), tier,
                assigneeType, assigneeUserId, humanState, mergeState, mergeRequestedAt, mergedBy, mergedAt, mergeNote);
    }

    public Task touched() {
        return new Task(id, title, brief, source, repo, branch, flow, status, progress, spend,
                model, agentType, workspaceDir, createdBy, error, createdAt, startedAt, finishedAt, Instant.now(), tier,
                assigneeType, assigneeUserId, humanState, mergeState, mergeRequestedAt, mergedBy, mergedAt, mergeNote);
    }

    /** Who is on it now: an agent (the default) or a person, with where their side stands. */
    public Task assignedTo(AssigneeType type, String userId, HumanTaskState state) {
        return new Task(id, title, brief, source, repo, branch, flow, status, progress, spend,
                model, agentType, workspaceDir, createdBy, error, createdAt, startedAt, finishedAt, Instant.now(), tier,
                type, userId, state, mergeState, mergeRequestedAt, mergedBy, mergedAt, mergeNote);
    }

    public Task withError(String newError) {
        return new Task(id, title, brief, source, repo, branch, flow, status, progress, spend,
                model, agentType, workspaceDir, createdBy, newError, createdAt, startedAt, finishedAt, Instant.now(), tier,
                assigneeType, assigneeUserId, humanState, mergeState, mergeRequestedAt, mergedBy, mergedAt, mergeNote);
    }

    public Task withHumanState(HumanTaskState state) {
        return new Task(id, title, brief, source, repo, branch, flow, status, progress, spend,
                model, agentType, workspaceDir, createdBy, error, createdAt, startedAt, finishedAt, Instant.now(), tier,
                assigneeType, assigneeUserId, state, mergeState, mergeRequestedAt, mergedBy, mergedAt, mergeNote);
    }

    /** Delivery now waits for a person (or records that they merged or rejected it). */
    public Task withMergeState(MergeState state, Instant requestedAt, String by, Instant at, String note) {
        return new Task(id, title, brief, source, repo, branch, flow, status, progress, spend,
                model, agentType, workspaceDir, createdBy, error, createdAt, startedAt, finishedAt, Instant.now(), tier,
                assigneeType, assigneeUserId, humanState, state, requestedAt, by, at, note);
    }

    private static int clamp(int p) {
        return Math.max(0, Math.min(100, p));
    }
}
