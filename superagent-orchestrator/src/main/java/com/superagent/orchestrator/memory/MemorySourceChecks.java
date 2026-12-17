package com.superagent.orchestrator.memory;

import com.superagent.core.knowledge.KnowledgeBase;
import com.superagent.core.knowledge.KnowledgeBaseAuth;
import com.superagent.core.knowledge.KnowledgeBaseStore;
import com.superagent.core.memory.MemorySourceAccess;
import com.superagent.files.FileService;
import com.superagent.task.TaskService;
import org.springframework.stereotype.Component;

import java.time.Instant;

/**
 * Whether a fact's source is visible to the person reading it: a task they may see, a file they may see, or an
 * external knowledge base they have authorised themselves. A conversation is already behind the agent or project the
 * reader reached, so {@code chat:} needs no further check.
 */
@Component
public class MemorySourceChecks implements MemorySourceAccess {

    private final org.springframework.beans.factory.ObjectProvider<TaskService> tasks;
    private final org.springframework.beans.factory.ObjectProvider<FileService> files;
    private final KnowledgeBaseStore bases;

    /**
     * TaskService and FileService are resolved on use, not injected as fields: both reach back to the project and
     * knowledge services, and holding either eagerly closes that into a startup cycle.
     */
    public MemorySourceChecks(org.springframework.beans.factory.ObjectProvider<TaskService> tasks,
                              org.springframework.beans.factory.ObjectProvider<FileService> files,
                              KnowledgeBaseStore bases) {
        this.tasks = tasks;
        this.files = files;
        this.bases = bases;
    }

    @Override
    public boolean canRead(String sourceRef, String reader) {
        if (sourceRef == null || sourceRef.isBlank()) {
            return true; // written by a person, from nowhere in particular
        }
        if (reader == null) {
            return false; // with no reader to check against, nothing sourced is shown
        }
        int colon = sourceRef.indexOf(':');
        if (colon <= 0) {
            return false; // malformed: never assume it is readable
        }
        String kind = sourceRef.substring(0, colon);
        String id = sourceRef.substring(colon + 1);
        if (id.isBlank()) {
            return false;
        }
        return switch (kind) {
            case "task" -> tasks.getObject().canView(id, reader);
            case "file" -> files.getObject().canRead(id, reader);
            case "kb" -> authorised(id, reader);
            // A conversation is already behind the agent the reader can use, or the project they are in (whose memory
            // is shared with every member), so it adds no restriction of its own.
            case "chat" -> true;
            default -> false; // an origin with no check of its own: kept out until one is added
        };
    }

    /** An external base's facts are shown only to someone whose own authorisation still works; the built-in one always. */
    private boolean authorised(String baseId, String reader) {
        if (KnowledgeBase.BUILTIN_ID.equals(baseId)) {
            return true; // the company's own indexed content, already narrowed by agent / project
        }
        KnowledgeBaseAuth auth = bases.auth(baseId, reader).orElse(null);
        return auth != null && KnowledgeBaseAuth.OK.equals(auth.status())
                && (auth.expiresAt() == null || auth.expiresAt().isAfter(Instant.now()));
    }
}
