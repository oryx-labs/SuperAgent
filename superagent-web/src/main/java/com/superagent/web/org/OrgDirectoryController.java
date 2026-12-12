package com.superagent.web.org;

import com.superagent.api.ApiPaths;
import com.superagent.api.ApiResponse;
import com.superagent.api.org.OrgDepartmentDto;
import com.superagent.platform.org.OrgService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * The department tree, id and name only, for every employee: pickers such as a project's visible departments need it,
 * while the organisation page itself (members, placements, managers) stays with administrators.
 */
@RestController
@RequestMapping(ApiPaths.DIRECTORY)
public class OrgDirectoryController {

    private final OrgService org;

    public OrgDirectoryController(OrgService org) {
        this.org = org;
    }

    @GetMapping("/departments")
    public ApiResponse<List<OrgDepartmentDto>> departments() {
        return ApiResponse.ok(org.tree());
    }
}
