package com.superagent.agent;

import com.superagent.core.agent.Agent;
import com.superagent.core.agent.AgentKind;
import com.superagent.core.agent.AgentMemberStore;
import com.superagent.core.agent.AgentStatus;
import com.superagent.core.agent.AgentStore;
import com.superagent.permission.PermissionRequired;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** M5: with the permission engine missing, a component denies unless the install explicitly says it has none. */
@Isolated // swaps the process-wide requirement
class AgentPermissionsMissingEngineTest {

    @Test
    void withoutTheEngineTheOwnerIsDeniedUnlessTheInstallSaysThereIsNone() {
        AgentStore store = mock(AgentStore.class);
        AgentMemberStore members = mock(AgentMemberStore.class);
        Agent agent = new Agent("a1", "助手", null, null, null, null, AgentStatus.ACTIVE, "ada", AgentKind.STANDARD,
                Instant.now(), Instant.now());
        when(store.find("a1")).thenReturn(Optional.of(agent));
        when(members.members("a1")).thenReturn(List.of());
        AgentPermissions access = new AgentPermissions(store, members);
        boolean before = PermissionRequired.required();
        try {
            PermissionRequired.set(true);
            assertThat(access.permits("ada", agent, AgentPermissions.USE)).isFalse();

            PermissionRequired.set(false);
            assertThat(access.permits("ada", agent, AgentPermissions.USE)).isTrue();
        } finally {
            PermissionRequired.set(before);
        }
    }
}
