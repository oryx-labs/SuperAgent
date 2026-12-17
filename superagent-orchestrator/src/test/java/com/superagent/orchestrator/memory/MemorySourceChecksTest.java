package com.superagent.orchestrator.memory;

import com.superagent.core.knowledge.KnowledgeBase;
import com.superagent.core.knowledge.KnowledgeBaseAuth;
import com.superagent.core.knowledge.KnowledgeBaseStore;
import com.superagent.files.FileService;
import com.superagent.task.TaskService;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A fact is shown only when its source is visible to the reader: a task, a file, or an authorised external base. */
class MemorySourceChecksTest {

    private final TaskService tasks = mock(TaskService.class);
    private final FileService files = mock(FileService.class);
    private final KnowledgeBaseStore bases = mock(KnowledgeBaseStore.class);
    private final org.springframework.beans.factory.ObjectProvider<TaskService> taskProvider = provider(tasks);
    private final org.springframework.beans.factory.ObjectProvider<FileService> fileProvider = provider(files);
    private final MemorySourceChecks checks = new MemorySourceChecks(taskProvider, fileProvider, bases);

    @SuppressWarnings("unchecked")
    private static <T> org.springframework.beans.factory.ObjectProvider<T> provider(T bean) {
        org.springframework.beans.factory.ObjectProvider<T> provider =
                mock(org.springframework.beans.factory.ObjectProvider.class);
        when(provider.getObject()).thenReturn(bean);
        return provider;
    }

    @Test
    void tasksAndFilesFollowTheirOwnPermissions() {
        when(tasks.canView("t1", "ada")).thenReturn(true);
        when(tasks.canView("t1", "bob")).thenReturn(false);
        when(files.canRead("f1", "ada")).thenReturn(true);

        assertThat(checks.canRead(null, "ada")).isTrue();      // a person's own note
        assertThat(checks.canRead("", "ada")).isTrue();
        assertThat(checks.canRead("chat:s1", "bob")).isTrue(); // the conversation is behind the agent/project they reached
        assertThat(checks.canRead("task:t1", "ada")).isTrue();
        assertThat(checks.canRead("task:t1", "bob")).isFalse();
        assertThat(checks.canRead("file:f1", "ada")).isTrue();
        assertThat(checks.canRead("file:f1", "bob")).isFalse();
        assertThat(checks.canRead("task:t1", null)).isFalse(); // no reader, no source to check against
        // Fail closed: an origin with no check of its own, a malformed ref or an empty id is never shown.
        assertThat(checks.canRead("requirement:12", "ada")).isFalse();
        assertThat(checks.canRead("somewhere:x", "ada")).isFalse();
        assertThat(checks.canRead("task", "ada")).isFalse();
        assertThat(checks.canRead("task:", "ada")).isFalse();
    }

    @Test
    void anExternalBasesFactsNeedTheReadersOwnWorkingAuthorisation() {
        when(bases.find(KnowledgeBase.BUILTIN_ID)).thenReturn(Optional.of(KnowledgeBase.builtin(Instant.now())));
        when(bases.auth("feishu", "ada")).thenReturn(Optional.of(new KnowledgeBaseAuth("feishu", "ada",
                KnowledgeBaseAuth.OK, "secret", Instant.now(), null)));
        when(bases.auth("feishu", "bob")).thenReturn(Optional.of(new KnowledgeBaseAuth("feishu", "bob",
                KnowledgeBaseAuth.EXPIRED, "secret", Instant.now(), Instant.now().minusSeconds(60))));

        assertThat(checks.canRead("kb:builtin", "ada")).isTrue();
        assertThat(checks.canRead("kb:feishu", "ada")).isTrue();
        assertThat(checks.canRead("kb:feishu", "bob")).isFalse(); // expired
        assertThat(checks.canRead("kb:feishu", "cat")).isFalse(); // never authorised
    }
}
