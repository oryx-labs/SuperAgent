package com.superagent.api.file;

import java.time.Instant;
import java.util.List;

/**
 * A work file as the UI shows it. {@code kind} is document | image | video | link | other; {@code origin} chat |
 * task | delivery | upload (a person sent it). {@code url} is set for a link. Where it came from is resolved to names ({@code agentName}, {@code taskTitle}, {@code ownerName}).
 * {@code messageIds} are the chat replies that produced it, for the file cards in a conversation;
 * {@code canManage} whether the caller may rename or delete it.
 */
public record WorkFileDto(
        String id,
        String name,
        String kind,
        String mimeType,
        long size,
        String storage,
        String origin,
        String owner,
        String ownerName,
        String agentId,
        String agentName,
        String agentAvatar,
        String taskId,
        String taskTitle,
        List<String> messageIds,
        boolean canManage,
        Instant createdAt,
        Instant updatedAt,
        List<String> tags,
        /** "" (not tagged yet), agent, auto or user. */
        String tagState,
        String url,
        /** Where the caller keeps it (folders are per person), or null when unfiled. */
        String folderId,
        /** Index state in the built-in knowledge base: indexed, name_only, failed, or null when not known. */
        String knowledgeStatus,
        /** Why indexing failed, when knowledgeStatus is failed. */
        String knowledgeError,
        /** When the file was put in the trash; null while it is live. */
        Instant deletedAt) {

    /** The shape before the trash's deletion time, so older callers and tests keep compiling. */
    public WorkFileDto(String id, String name, String kind, String mimeType, long size, String storage, String origin,
                       String owner, String ownerName, String agentId, String agentName, String agentAvatar,
                       String taskId, String taskTitle, List<String> messageIds, boolean canManage, Instant createdAt,
                       Instant updatedAt, List<String> tags, String tagState, String url, String folderId,
                       String knowledgeStatus, String knowledgeError) {
        this(id, name, kind, mimeType, size, storage, origin, owner, ownerName, agentId, agentName, agentAvatar,
                taskId, taskTitle, messageIds, canManage, createdAt, updatedAt, tags, tagState, url, folderId,
                knowledgeStatus, knowledgeError, null);
    }

    /** The shape before the knowledge index state, so older callers and tests keep compiling. */
    public WorkFileDto(String id, String name, String kind, String mimeType, long size, String storage, String origin,
                       String owner, String ownerName, String agentId, String agentName, String agentAvatar,
                       String taskId, String taskTitle, List<String> messageIds, boolean canManage, Instant createdAt,
                       Instant updatedAt, List<String> tags, String tagState, String url, String folderId) {
        this(id, name, kind, mimeType, size, storage, origin, owner, ownerName, agentId, agentName, agentAvatar,
                taskId, taskTitle, messageIds, canManage, createdAt, updatedAt, tags, tagState, url, folderId,
                null, null, null);
    }
}
