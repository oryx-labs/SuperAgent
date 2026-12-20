package com.superagent.web.permission;

import com.superagent.api.ApiResponse;
import com.superagent.api.ApiPaths;
import com.superagent.api.permission.PermissionDtos;
import com.superagent.core.permission.PermissionGroupSource;
import com.superagent.permission.ExternalGroupSync;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Directory sync for external groups (docs/superagent-permission.html §4.2): the SCIM / LDAP sources a company pulls
 * groups from, their sync status and the groups that came in. Admin-only, checked again in every handler.
 */
@RestController
public class PermissionGroupSyncController {

    private final ExternalGroupSync sync;

    public PermissionGroupSyncController(ExternalGroupSync sync) {
        this.sync = sync;
    }

    @GetMapping(ApiPaths.ADMIN_PERMISSION + "/group-sources")
    public ApiResponse<List<PermissionDtos.GroupSource>> sources(Authentication auth) {
        PermissionController.requireAdmin(auth);
        return ApiResponse.ok(sync.list().stream().map(PermissionGroupSyncController::view).toList());
    }

    @PutMapping(ApiPaths.ADMIN_PERMISSION + "/group-sources/{id}")
    public ApiResponse<PermissionDtos.GroupSource> save(@PathVariable String id,
                                                        @RequestBody PermissionDtos.GroupSourceInput body,
                                                        Authentication auth) {
        PermissionController.requireAdmin(auth);
        if (body == null) {
            throw new IllegalArgumentException("缺少同步来源");
        }
        PermissionGroupSource saved = sync.save(id, new ExternalGroupSync.SourceInput(body.kind(), body.enabled(),
                body.endpoint(), body.configJson(), body.secret(), body.syncMinutes()), auth.getName());
        return ApiResponse.ok(view(saved));
    }

    @DeleteMapping(ApiPaths.ADMIN_PERMISSION + "/group-sources/{id}")
    public ApiResponse<Void> delete(@PathVariable String id, Authentication auth) {
        PermissionController.requireAdmin(auth);
        sync.delete(id, auth.getName());
        return ApiResponse.empty();
    }

    /** Syncs one source now and reports what came in; a failure is recorded on the source and returned as an error. */
    @PostMapping(ApiPaths.ADMIN_PERMISSION + "/group-sources/{id}/sync")
    public ApiResponse<PermissionDtos.GroupSync> sync(@PathVariable String id, Authentication auth) {
        PermissionController.requireAdmin(auth);
        ExternalGroupSync.SyncResult r = sync.sync(id);
        return ApiResponse.ok(new PermissionDtos.GroupSync(r.groups(), r.members(), r.status(), r.error()));
    }

    @GetMapping(ApiPaths.ADMIN_PERMISSION + "/groups")
    public ApiResponse<List<PermissionDtos.Group>> groups(Authentication auth) {
        PermissionController.requireAdmin(auth);
        return ApiResponse.ok(sync.groups().stream().map(g -> new PermissionDtos.Group(g.group().id(),
                g.group().source(), g.group().externalId(), g.group().name(), g.members(),
                g.group().syncedAt())).toList());
    }

    private static PermissionDtos.GroupSource view(PermissionGroupSource s) {
        return new PermissionDtos.GroupSource(s.id(), s.kind(), s.enabled(), s.endpoint(), s.configJson(),
                s.secretCipher() != null && !s.secretCipher().isBlank(), s.syncMinutes(), s.lastStatus(),
                s.lastError(), s.lastSyncAt(), s.updatedBy(), s.updatedAt());
    }
}
