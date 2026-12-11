package com.superagent.web.org;

import com.superagent.api.ApiPaths;
import com.superagent.api.ApiResponse;
import com.superagent.api.org.OrgDepartmentDto;
import com.superagent.api.org.OrgMemberDto;
import com.superagent.api.org.OrgOverviewDto;
import com.superagent.api.org.OrgRequests;
import com.superagent.api.org.OrgSuiteDto;
import com.superagent.core.org.OrgSyncRun;
import com.superagent.event.orgsync.OrgSyncService;
import com.superagent.platform.org.OrgService;
import com.superagent.platform.org.OrgSuiteService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** The company's organisation: department tree, member placement and direct managers (admins; enforced by SecurityConfig). */
@RestController
public class OrgDirectoryController {

    private final OrgService org;
    private final OrgSuiteService suite;
    private final OrgSyncService sync;

    public OrgDirectoryController(OrgService org, OrgSuiteService suite, OrgSyncService sync) {
        this.org = org;
        this.suite = suite;
        this.sync = sync;
    }

    @GetMapping(ApiPaths.ORG + "/suite")
    public ApiResponse<OrgSuiteDto> suite() {
        return ApiResponse.ok(suite.get());
    }

    @PutMapping(ApiPaths.ORG + "/suite")
    public ApiResponse<OrgSuiteDto> saveSuite(@RequestBody OrgSuiteDto.Save request) {
        return ApiResponse.ok(suite.save(request));
    }

    @PostMapping(ApiPaths.ORG + "/sync")
    public ApiResponse<OrgSyncRun> syncNow() {
        return ApiResponse.ok(sync.sync());
    }

    @GetMapping(ApiPaths.ORG)
    public ApiResponse<OrgOverviewDto> overview() {
        return ApiResponse.ok(org.overview());
    }

    @GetMapping(ApiPaths.ORG + "/departments")
    public ApiResponse<List<OrgDepartmentDto>> departments() {
        return ApiResponse.ok(org.tree());
    }

    @PostMapping(ApiPaths.ORG + "/departments")
    public ApiResponse<OrgDepartmentDto> createDepartment(@RequestBody OrgRequests.SaveDepartment request) {
        return ApiResponse.ok(org.createDepartment(request));
    }

    @PutMapping(ApiPaths.ORG + "/departments/{id}")
    public ApiResponse<OrgDepartmentDto> updateDepartment(@PathVariable String id,
                                                          @RequestBody OrgRequests.SaveDepartment request) {
        return ApiResponse.ok(org.updateDepartment(id, request));
    }

    @DeleteMapping(ApiPaths.ORG + "/departments/{id}")
    public ApiResponse<Void> deleteDepartment(@PathVariable String id) {
        org.deleteDepartment(id);
        return ApiResponse.empty();
    }

    /** Everyone, one department's subtree, or {@code departmentId=unassigned}. */
    @GetMapping(ApiPaths.ORG + "/members")
    public ApiResponse<List<OrgMemberDto>> members(@RequestParam(required = false) String departmentId) {
        return ApiResponse.ok(org.members(departmentId));
    }

    @PutMapping(ApiPaths.ORG + "/members/{userId}")
    public ApiResponse<OrgMemberDto> updateMember(@PathVariable String userId,
                                                  @RequestBody OrgRequests.SaveMember request) {
        return ApiResponse.ok(org.updateMember(userId, request));
    }

    /** Dragging someone onto a department adds it without touching their other ones. */
    @PostMapping(ApiPaths.ORG + "/members/{userId}/departments/{departmentId}")
    public ApiResponse<OrgMemberDto> addToDepartment(@PathVariable String userId, @PathVariable String departmentId) {
        return ApiResponse.ok(org.addToDepartment(userId, departmentId));
    }
}
