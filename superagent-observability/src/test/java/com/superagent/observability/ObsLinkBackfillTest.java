package com.superagent.observability;

import com.superagent.core.observability.ObsStatus;
import com.superagent.core.project.ProjectAccess;
import com.superagent.core.task.TaskAgentStore;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ObsLinkBackfillTest {

    @Test
    void olderTaskTracesGetTheirAgentAndProjectAcrossBatches() {
        ObsH2 db = new ObsH2();
        TaskAgentStore agents = mock(TaskAgentStore.class);
        ProjectAccess projects = mock(ProjectAccess.class);
        when(agents.agentOf(anyString())).thenReturn(Optional.of("agent-1"));
        when(projects.projectOfTask(anyString())).thenAnswer(i -> "t0".equals(i.getArgument(0))
                ? Optional.of("apollo") : Optional.empty());
        ObsLinkBackfill backfill = new ObsLinkBackfill(db.detail, null);
        backfill.setTaskAgents(agents);
        backfill.setProjects(projects);
        Instant now = Instant.now();
        TenantContext.run(ObsH2.COMPANY, () -> {
            int n = ObsLinkBackfill.BATCH + 20;
            for (int i = 0; i < n; i++) {
                db.detail.saveTrace(ObsH2.task("t" + i, "ada", ObsStatus.OK, now.minusSeconds(i + 1), 10, Map.of()));
            }

            assertThat(backfill.fill()).isEqualTo(n);
            assertThat(db.detail.findTrace("task:t0")).get().satisfies(t -> {
                assertThat(t.agentId()).isEqualTo("agent-1");
                assertThat(t.projectId()).isEqualTo("apollo");
            });
            assertThat(db.detail.findTrace("task:t" + (n - 1))).get()
                    .satisfies(t -> assertThat(t.agentId()).isEqualTo("agent-1"));
            assertThat(backfill.fill()).isZero(); // nothing new to fill the second time
        });
    }
}
