package com.superagent.project;

import com.superagent.api.project.ProjectCommandDto;
import com.superagent.core.project.Project;
import com.superagent.core.project.ProjectCommand;
import com.superagent.core.project.ProjectCommandStore;
import com.superagent.core.project.ProjectStore;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * A project's command queue (docs/superagent-project.html §9): instructions from outside the project chat go in here,
 * the project SuperAgent reads pending ones in its background rounds and marks them handled. The chat box itself is a
 * normal conversation and never enters this queue.
 */
@Service
public class ProjectCommandService {

    /** The longest content kept; anything beyond is cut rather than failing a channel's message. */
    static final int MAX_CONTENT = 16_000;
    static final int MAX_SENDER = 128;
    static final int MAX_KEY = 200;

    private final ProjectCommandStore store;
    private final ProjectStore projects;
    private final ProjectService service;

    public ProjectCommandService(ProjectCommandStore store, ProjectStore projects, ProjectService service) {
        this.store = store;
        this.projects = projects;
        this.service = service;
    }

    /**
     * Puts an instruction in the project's queue. With {@code externalKey}, a repeat of the same instruction (a channel
     * message delivered twice) returns the one already there instead of adding another.
     */
    public ProjectCommand enqueue(String projectId, String source, String sender, String content, String externalKey) {
        Project p = projects.find(projectId).orElseThrow(() -> new ProjectNotFoundException(projectId));
        if (p.archived()) {
            throw new ProjectArchivedException();
        }
        String text = content == null ? "" : content.strip();
        if (text.isEmpty()) {
            throw new IllegalArgumentException("指令内容不能为空");
        }
        if (text.length() > MAX_CONTENT) {
            text = text.substring(0, MAX_CONTENT);
        }
        String src = source == null || source.isBlank() ? ProjectCommand.SOURCE_API : source.strip().toLowerCase();
        if (src.length() > 32) {
            src = src.substring(0, 32);
        }
        String key = externalKey == null || externalKey.isBlank() ? null
                : externalKey.strip().length() > MAX_KEY ? externalKey.strip().substring(0, MAX_KEY) : externalKey.strip();
        if (key != null) {
            Optional<ProjectCommand> existing = store.findByExternal(projectId, key);
            if (existing.isPresent()) {
                return existing.get();
            }
        }
        String from = sender == null || sender.isBlank() ? null
                : sender.strip().length() > MAX_SENDER ? sender.strip().substring(0, MAX_SENDER) : sender.strip();
        ProjectCommand command = new ProjectCommand(UUID.randomUUID().toString(), projectId, src, from, text,
                ProjectCommand.STATUS_PENDING, key, Instant.now(), null, List.of());
        store.save(command);
        return command;
    }

    /** The project's queue for a member to see: pending and handled, newest first. */
    public List<ProjectCommandDto> list(String projectId, String user) {
        service.get(projectId, user); // only someone who may see the project sees its queue
        return store.list(projectId).stream().map(ProjectCommandService::dto).toList();
    }

    /**
     * Adds an instruction from a member through the API (another channel, a script): sent by {@code user}. Needs the
     * same permission as any other change in the project (an active member allowed to use it, the project not
     * archived); reading the queue only needs to see the project.
     */
    public ProjectCommandDto add(String projectId, String user, String source, String sender, String content,
                                 String externalKey) {
        service.requireWritable(projectId, user);
        Project p = projects.find(projectId).orElseThrow(() -> new ProjectNotFoundException(projectId));
        if (p.archived()) {
            throw new ProjectArchivedException();
        }
        return dto(enqueue(projectId, source == null || source.isBlank() ? ProjectCommand.SOURCE_API : source,
                sender == null || sender.isBlank() ? user : sender, content, externalKey));
    }

    public List<ProjectCommand> pending(String projectId) {
        return store.listPending(projectId);
    }

    /** Marks the batch handled; {@code taskIds}: the tasks the round created for them. */
    public void markHandled(String projectId, List<String> ids, List<String> taskIds) {
        store.markHandled(projectId, ids, taskIds == null ? List.of() : taskIds, Instant.now());
    }

    public void markHandled(String projectId, List<String> ids) {
        markHandled(projectId, ids, List.of());
    }

    /** Removes handled commands older than {@code keepDays} days; how many went. */
    public int purgeHandled(int keepDays) {
        if (keepDays < 1) {
            return 0;
        }
        return store.deleteHandledBefore(Instant.now().minus(java.time.Duration.ofDays(keepDays)));
    }

    /** Projects with pending instructions now, for the background loop. */
    public List<String> projectsWithPending() {
        return store.projectsWithPending();
    }

    private static ProjectCommandDto dto(ProjectCommand c) {
        return new ProjectCommandDto(c.id(), c.projectId(), c.source(), c.sender(), c.content(), c.status(),
                c.createdAt(), c.handledAt(), c.taskIds());
    }
}
