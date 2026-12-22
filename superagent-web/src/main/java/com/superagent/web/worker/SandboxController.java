package com.superagent.web.worker;

import com.superagent.api.ApiPaths;
import com.superagent.api.ApiResponse;
import com.superagent.api.sandbox.SandboxDesc;
import com.superagent.core.error.BusyException;
import com.superagent.core.sandbox.Sandbox;
import com.superagent.worker.hub.SandboxService;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.List;

/** Persistent sandboxes of the current company (docs/superagent-runtime-isolation.html §16): admins see and manage them. */
@RestController
public class SandboxController {

    private final SandboxService sandboxes;

    public SandboxController(SandboxService sandboxes) {
        this.sandboxes = sandboxes;
    }

    @GetMapping(ApiPaths.SANDBOXES)
    public ApiResponse<List<SandboxDesc>> list(Authentication auth) {
        requireAdmin(auth);
        return ApiResponse.ok(sandboxes.list().stream().map(this::desc).toList());
    }

    @PostMapping(ApiPaths.SANDBOXES + "/{id}/stop")
    public ApiResponse<SandboxDesc> stop(@PathVariable String id, Authentication auth) {
        requireAdmin(auth);
        return ApiResponse.ok(desc(io(() -> sandboxes.stop(id))));
    }

    @PostMapping(ApiPaths.SANDBOXES + "/{id}/reset")
    public ApiResponse<SandboxDesc> reset(@PathVariable String id, Authentication auth) {
        requireAdmin(auth);
        return ApiResponse.ok(desc(io(() -> sandboxes.reset(id))));
    }

    /** Hands the sandbox to another employee or project: its ownership record changes, its data stays. */
    @PostMapping(ApiPaths.SANDBOXES + "/{id}/handover")
    public ApiResponse<SandboxDesc> handover(@PathVariable String id,
                                             @org.springframework.web.bind.annotation.RequestBody
                                             com.superagent.api.sandbox.SandboxHandover body, Authentication auth) {
        requireAdmin(auth);
        return ApiResponse.ok(desc(sandboxes.handoverById(id, body == null ? null : body.kind(),
                body == null ? null : body.ownerId())));
    }

    @DeleteMapping(ApiPaths.SANDBOXES + "/{id}")
    public ApiResponse<Void> remove(@PathVariable String id, Authentication auth) {
        requireAdmin(auth);
        io(() -> {
            sandboxes.remove(id);
            return null;
        });
        return ApiResponse.ok(null);
    }

    private SandboxDesc desc(Sandbox s) {
        long seconds = sandboxes.usage(s.id()).stream()
                .mapToLong(com.superagent.core.sandbox.SandboxUsage::runningSeconds).sum();
        return new SandboxDesc(s.id(), s.kind(), s.ownerId(), s.workerId(), s.isolation(), s.status(), s.containerRef(),
                s.volumeRef(), s.lastUsedAt(), s.lastStartedAt(), s.stoppedAt(), s.createdAt(), seconds,
                sandboxes.costUsd(s.id()));
    }

    private static <T> T io(java.util.concurrent.Callable<T> work) {
        try {
            return work.call();
        } catch (IOException e) {
            throw new BusyException(e.getMessage());
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static void requireAdmin(Authentication auth) {
        boolean admin = auth != null && auth.getAuthorities().stream()
                .map(org.springframework.security.core.GrantedAuthority::getAuthority)
                .anyMatch("ROLE_ADMIN"::equals);
        if (!admin) {
            throw new com.superagent.core.error.ForbiddenException("只有管理员可以管理沙箱");
        }
    }
}
