package com.superagent.web.org;

import com.superagent.api.org.OrgMemberDto;
import com.superagent.api.org.OrgOverviewDto;
import com.superagent.api.org.OrgOwnerDto;
import com.superagent.api.org.OrgPendingMemberDto;
import com.superagent.api.org.OrgRequests;
import com.superagent.api.org.OrgSuiteDto;
import com.superagent.api.org.OrgSyncConflictDto;
import com.superagent.core.org.OrgSyncRun;
import com.superagent.event.orgsync.OrgSyncService;
import com.superagent.platform.org.OrgPendingService;
import com.superagent.platform.org.OrgService;
import com.superagent.platform.org.OrgSuiteService;
import com.superagent.platform.org.OrgSyncConflictService;
import com.superagent.platform.tenant.OwnershipService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The organisation page's endpoints: what the page loads first (overview, pending, conflicts) and the writes behind it. */
class OrgAdminControllerTest {

    private final OrgService org = mock(OrgService.class);
    private final OrgPendingService pending = mock(OrgPendingService.class);
    private final OrgSyncConflictService conflicts = mock(OrgSyncConflictService.class);
    private final OrgSuiteService suite = mock(OrgSuiteService.class);
    private final OrgSyncService sync = mock(OrgSyncService.class);
    private final OwnershipService ownership = mock(OwnershipService.class);
    private MockMvc mvc;

    private static UsernamePasswordAuthenticationToken auth(String user) {
        return UsernamePasswordAuthenticationToken.authenticated(user, null, List.of());
    }

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(
                new OrgAdminController(org, pending, conflicts, suite, sync, ownership)).build();
    }

    @Test
    void thePageLoadsTheTreePendingMembersAndConflicts() throws Exception {
        OrgOverviewDto overview = new OrgOverviewDto("manual", null, null, null, null, null, null, null, false,
                null, null, List.of(), List.of(member("u-1", "Ada")));
        when(org.overview()).thenReturn(overview);
        when(pending.list()).thenReturn(List.of(new OrgPendingMemberDto("p-1", "Bo", "138", "Engineer",
                List.of("Platform"), "Ada", Instant.parse("2026-01-02T03:04:05Z"))));
        when(conflicts.open()).thenReturn(List.of(new OrgSyncConflictDto("c-1", "duplicate", "Bo", "two accounts",
                "open", Instant.parse("2026-01-02T03:04:05Z"))));

        mvc.perform(get("/api/v1/org")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.syncMode").value("manual"))
                .andExpect(jsonPath("$.data.members[0].displayName").value("Ada"));
        mvc.perform(get("/api/v1/org/pending")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].name").value("Bo"));
        mvc.perform(get("/api/v1/org/conflicts")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value("c-1"));
    }

    @Test
    void writesCarryTheSignedInAdministratorAndTheRequestBody() throws Exception {
        when(org.updateMember(eq("u-2"), eq(new OrgRequests.SaveMember(List.of("d-1"), "d-1", "Lead", null,
                List.of("USER"))), eq("admin-1"))).thenReturn(member("u-2", "Cy"));
        mvc.perform(put("/api/v1/org/members/u-2").principal(auth("admin-1"))
                        .contentType("application/json")
                        .content("{\"departmentIds\":[\"d-1\"],\"primaryDepartmentId\":\"d-1\",\"title\":\"Lead\",\"roles\":[\"USER\"]}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.userId").value("u-2"));

        mvc.perform(post("/api/v1/org/conflicts/c-1/resolve").principal(auth("admin-1"))
                        .contentType("application/json").content("{\"action\":\"dismiss\",\"userId\":null}"))
                .andExpect(status().isOk());
        verify(conflicts).resolve("c-1", "dismiss", null, "admin-1");
    }

    @Test
    void suiteOwnerAndSyncHistoryAreServed() throws Exception {
        when(suite.get()).thenReturn(new OrgSuiteDto("feishu", true));
        when(ownership.current("admin-1")).thenReturn(new OrgOwnerDto("u-1", "Ada", false));
        when(sync.recent(10)).thenReturn(List.of(new OrgSyncRun("r-1", "feishu",
                Instant.parse("2026-01-02T03:04:05Z"), Instant.parse("2026-01-02T03:04:09Z"), "ok", 3, 2, 1, 0, null)));

        mvc.perform(get("/api/v1/org/suite")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.provider").value("feishu"));
        mvc.perform(get("/api/v1/org/owner").principal(auth("admin-1"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("Ada"));
        mvc.perform(get("/api/v1/org/sync/runs?limit=10")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].added").value(2));
    }

    private static OrgMemberDto member(String userId, String name) {
        return new OrgMemberDto(userId, userId, name, null, null, List.of("USER"), true, null, List.of());
    }
}
