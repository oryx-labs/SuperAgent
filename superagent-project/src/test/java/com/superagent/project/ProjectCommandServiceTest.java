package com.superagent.project;

import com.superagent.api.project.ProjectCommandDto;
import com.superagent.core.project.Project;
import com.superagent.core.project.ProjectCommand;
import com.superagent.core.project.ProjectCommandStore;
import com.superagent.core.project.ProjectStatus;
import com.superagent.core.project.ProjectStore;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/** A project's command queue: dedupe by external key, archived projects refuse, handled ones leave the pending list. */
class ProjectCommandServiceTest {

    private static final class MemoryStore implements ProjectCommandStore {
        final Map<String, ProjectCommand> rows = new ConcurrentHashMap<>();

        @Override public void save(ProjectCommand c) { rows.put(c.id(), c); }
        @Override public Optional<ProjectCommand> find(String id) { return Optional.ofNullable(rows.get(id)); }
        @Override public Optional<ProjectCommand> findByExternal(String projectId, String externalKey) {
            return rows.values().stream().filter(c -> c.projectId().equals(projectId)
                    && externalKey != null && externalKey.equals(c.externalKey())).findFirst();
        }
        @Override public List<ProjectCommand> list(String projectId) {
            return rows.values().stream().filter(c -> c.projectId().equals(projectId))
                    .sorted(Comparator.comparing(ProjectCommand::createdAt).reversed()).toList();
        }
        @Override public List<ProjectCommand> listPending(String projectId) {
            return rows.values().stream().filter(c -> c.projectId().equals(projectId) && c.pending())
                    .sorted(Comparator.comparing(ProjectCommand::createdAt)).toList();
        }
        @Override public void markHandled(String projectId, List<String> ids, List<String> taskIds, Instant at) {
            for (String id : ids) {
                ProjectCommand c = rows.get(id);
                if (c != null && c.projectId().equals(projectId) && c.pending()) {
                    rows.put(id, c.handled(at, taskIds));
                }
            }
        }
        @Override public int deleteHandledBefore(Instant before) {
            int n = 0;
            for (var it = rows.entrySet().iterator(); it.hasNext(); ) {
                ProjectCommand c = it.next().getValue();
                if (!c.pending() && c.handledAt() != null && c.handledAt().isBefore(before)) {
                    it.remove();
                    n++;
                }
            }
            return n;
        }
        @Override public List<String> projectsWithPending() {
            return rows.values().stream().filter(ProjectCommand::pending).map(ProjectCommand::projectId).distinct().toList();
        }
    }

    private final MemoryStore store = new MemoryStore();
    private final ProjectStore projects = mock(ProjectStore.class);
    private final ProjectService service = mock(ProjectService.class);
    private final ProjectCommandService commands = new ProjectCommandService(store, projects, service);

    private void project(String id, boolean archived) {
        Instant now = Instant.now();
        org.mockito.Mockito.when(projects.find(id)).thenReturn(Optional.of(new Project(id, "P", "",
                "ada", archived ? ProjectStatus.ARCHIVED : ProjectStatus.ACTIVE, now, now, archived ? now : null)));
    }

    @Test
    void enqueueDeduplicatesByExternalKeyAndRejectsArchivedOrEmpty() {
        project("p1", false);
        project("p2", true);

        ProjectCommand first = commands.enqueue("p1", "channel", "bob", "把登录页改一下", "msg-1");
        ProjectCommand again = commands.enqueue("p1", "channel", "bob", "把登录页改一下", "msg-1");
        assertThat(again.id()).isEqualTo(first.id());
        assertThat(commands.pending("p1")).hasSize(1);
        assertThat(commands.projectsWithPending()).containsExactly("p1");

        assertThatThrownBy(() -> commands.enqueue("p1", "api", null, "  ", null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> commands.enqueue("p2", "channel", "bob", "改一下", null))
                .isInstanceOf(ProjectArchivedException.class);
    }

    @Test
    void handledCommandsLeaveThePendingListAndKeepTheTasksMadeForThem() {
        project("p1", false);
        ProjectCommand a = commands.enqueue("p1", "channel", "bob", "一", null);
        ProjectCommand b = commands.enqueue("p1", "task", "system", "二", null);

        commands.markHandled("p1", List.of(a.id()), List.of("t1", "t2"));

        assertThat(commands.pending("p1")).extracting(ProjectCommand::id).containsExactly(b.id());
        assertThat(store.list("p1")).hasSize(2);
        assertThat(store.find(a.id()).orElseThrow().taskIds()).containsExactly("t1", "t2");
        assertThat(commands.list("p1", "ada")).filteredOn(c -> c.id().equals(a.id()))
                .singleElement().satisfies(c -> assertThat(c.taskIds()).containsExactly("t1", "t2"));
    }

    @Test
    void oldHandledCommandsArePurgedWhilePendingOnesStay() {
        project("p1", false);
        ProjectCommand old = commands.enqueue("p1", "channel", "bob", "旧", null);
        ProjectCommand open = commands.enqueue("p1", "channel", "bob", "新", null);
        commands.markHandled("p1", List.of(old.id()));
        ProjectCommand aged = store.find(old.id()).orElseThrow()
                .handled(Instant.now().minus(java.time.Duration.ofDays(40)), List.of());
        store.save(aged);

        assertThat(commands.purgeHandled(30)).isEqualTo(1);
        assertThat(store.find(old.id())).isEmpty();
        assertThat(store.find(open.id())).isPresent();
    }

    @Test
    void anApiInstructionIsSentByTheCallerAndAMemberSeesTheQueue() {
        project("p1", false);
        ProjectCommandDto added = commands.add("p1", "ada", null, null, "把页面整理一下", null);
        assertThat(added.source()).isEqualTo("api");
        assertThat(added.sender()).isEqualTo("ada");
        assertThat(added.status()).isEqualTo("pending");
        List<ProjectCommandDto> list = commands.list("p1", "ada");
        assertThat(list).hasSize(1);
        org.mockito.Mockito.verify(service, org.mockito.Mockito.atLeastOnce()).get("p1", "ada");
        org.mockito.Mockito.verify(service).requireWritable("p1", "ada");
    }

    @Test
    void addingNeedsWritePermissionInTheProject() {
        project("p1", false);
        org.mockito.Mockito.doThrow(new ProjectForbiddenException("no"))
                .when(service).requireWritable("p1", "outsider");

        assertThatThrownBy(() -> commands.add("p1", "outsider", null, null, "x", null))
                .isInstanceOf(ProjectForbiddenException.class);
        assertThat(commands.pending("p1")).isEmpty();
    }
}
