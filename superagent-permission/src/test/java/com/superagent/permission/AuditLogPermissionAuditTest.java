package com.superagent.permission;

import com.superagent.core.audit.AuditEvent;
import com.superagent.core.audit.AuditRecorder;
import com.superagent.core.permission.Decision;
import com.superagent.core.permission.PermissionRequest;
import com.superagent.core.permission.ResourceRef;
import com.superagent.core.permission.Subject;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

/** Decisions are written asynchronously into the audit trail, with what happened, why, how fast and the context. */
class AuditLogPermissionAuditTest {

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private record Written(String tenant, String actor, String action, String targetType, String targetId,
                           String result, String detail) {
    }

    @Test
    void writesAllowAndDenyDecisionsWithTheirFacts() throws Exception {
        List<Written> written = new CopyOnWriteArrayList<>();
        AuditRecorder recorder = mock(AuditRecorder.class);
        doAnswer(inv -> {
            written.add(new Written(TenantContext.current().orElse(null), inv.getArgument(0),
                    inv.getArgument(1), inv.getArgument(2), inv.getArgument(3), inv.getArgument(5),
                    inv.getArgument(6)));
            return null;
        }).when(recorder).recordOutcome(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any());

        AuditLogPermissionAudit audit = new AuditLogPermissionAudit(recorder);
        audit.start();
        try {
            Subject alice = new Subject("u1", Set.of("USER"), Set.of(), Set.of(), Map.of(), "a1");
            PermissionRequest request = new PermissionRequest(alice, "invoke",
                    new ResourceRef("company_mcp.tool", "ticketing_get", Map.of("risk", "read")),
                    Map.of("runKind", "chat"));
            audit.record("acme", request, Decision.allow(Decision.SOURCE_BUILTIN, "被规则 r1 允许", "r1"), 3);
            audit.record("acme", request, Decision.deny(Decision.SOURCE_EXTERNAL, "无权限", null).withCached(true), 7);

            long deadline = System.currentTimeMillis() + 2000;
            while (written.size() < 2 && System.currentTimeMillis() < deadline) {
                Thread.sleep(20);
            }
            assertThat(written).hasSize(2);
            Written allow = written.get(0);
            assertThat(allow.tenant()).isEqualTo("acme");
            assertThat(allow.actor()).isEqualTo("u1");
            assertThat(allow.action()).isEqualTo("permission.allow");
            assertThat(allow.targetType()).isEqualTo("company_mcp.tool");
            assertThat(allow.targetId()).isEqualTo("ticketing_get");
            assertThat(allow.result()).isEqualTo(AuditEvent.SUCCESS);
            assertThat(allow.detail()).contains("result=allow", "source=builtin", "rule=r1", "cached=false",
                    "ms=3", "action=invoke", "agent=a1", "context={runKind=chat}", "reason=被规则 r1 允许");
            Written deny = written.get(1);
            assertThat(deny.action()).isEqualTo("permission.deny");
            assertThat(deny.result()).isEqualTo(AuditEvent.FAILURE);
            assertThat(deny.detail()).contains("result=deny", "source=external", "cached=true", "reason=无权限");
        } finally {
            audit.stop();
        }
    }
}
