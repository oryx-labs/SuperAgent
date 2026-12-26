package com.superagent.web.worker;

import com.superagent.api.ApiPaths;
import com.superagent.api.ApiResponse;
import com.superagent.api.worker.NewRegistrationTokenDto;
import com.superagent.api.worker.RegistrationTokenDto;
import com.superagent.api.worker.RegistrationTokenRequest;
import com.superagent.api.worker.WorkerDto;
import com.superagent.core.worker.Worker;
import com.superagent.worker.hub.WorkerRegistry;
import com.superagent.worker.hub.WorkerService;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** The platform's Workers: the operator manages them; a company's admins see the machines its runs may use. */
@RestController
public class WorkerController {

    private final WorkerService workers;
    private final WorkerRegistry registry;
    private final com.superagent.core.user.UserStore users;
    /** Isolation policy (platform default + company minimum); null only in a test that builds this controller alone. */
    private com.superagent.worker.hub.IsolationSettings isolation;
    /** Persistent sandbox settings; null only in a test that builds this controller alone. */
    private com.superagent.worker.hub.SandboxSettings sandboxes;
    /** Latest published version of each managed CLI; null only in a test that builds this controller alone. */
    private com.superagent.platform.provider.CliLatestVersions cliLatest;

    public WorkerController(WorkerService workers, WorkerRegistry registry, com.superagent.core.user.UserStore users) {
        this.workers = workers;
        this.registry = registry;
        this.users = users;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setIsolation(com.superagent.worker.hub.IsolationSettings isolation) {
        this.isolation = isolation;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setSandboxes(com.superagent.worker.hub.SandboxSettings sandboxes) {
        this.sandboxes = sandboxes;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setCliLatest(com.superagent.platform.provider.CliLatestVersions cliLatest) {
        this.cliLatest = cliLatest;
    }

    /** The latest published version of each managed CLI, for the CLI list beside the installed one. */
    @GetMapping(ApiPaths.WORKERS + "/cli-latest")
    public ApiResponse<Map<String, String>> cliLatest(Authentication auth) {
        requireAdmin(auth);
        return ApiResponse.ok(cliLatest == null ? Map.of() : cliLatest.latest());
    }

    /** The company's persistent sandbox settings (one sandbox per employee, one per project). */
    @GetMapping(ApiPaths.WORKERS + "/sandbox")
    public ApiResponse<com.superagent.api.settings.SandboxSettingsDto> sandboxSettings(Authentication auth) {
        requireAdmin(auth);
        return ApiResponse.ok(sandboxDto());
    }

    /** Changes the persistent sandbox settings; every field is taken as sent and checked. */
    @PutMapping(ApiPaths.WORKERS + "/sandbox")
    public ApiResponse<com.superagent.api.settings.SandboxSettingsDto> updateSandboxSettings(
            @RequestBody com.superagent.api.settings.SandboxSettingsDto body, Authentication auth) {
        requireAdmin(auth);
        if (sandboxes == null) {
            throw new IllegalStateException("sandbox settings are not available");
        }
        if (body != null) {
            sandboxes.setIdleStopMinutes(body.idleStopMinutes());
            sandboxes.setAutoDestroy(body.autoDestroy());
            sandboxes.setDestroyAfterDays(body.destroyAfterDays());
            sandboxes.setCpus(body.cpus());
            sandboxes.setMemoryMb(body.memoryMb());
            sandboxes.setDiskGb(body.diskGb());
            sandboxes.setMaxRuns(body.maxRuns());
            sandboxes.setCostPerHour(body.costPerHour());
        }
        return sandboxSettings(auth);
    }

    private com.superagent.api.settings.SandboxSettingsDto sandboxDto() {
        if (sandboxes == null) {
            return new com.superagent.api.settings.SandboxSettingsDto(
                    com.superagent.worker.hub.SandboxSettings.DEFAULT_IDLE_STOP_MINUTES,
                    com.superagent.worker.hub.SandboxSettings.DEFAULT_AUTO_DESTROY,
                    com.superagent.worker.hub.SandboxSettings.DEFAULT_DESTROY_AFTER_DAYS,
                    com.superagent.worker.hub.SandboxSettings.DEFAULT_CPUS,
                    com.superagent.worker.hub.SandboxSettings.DEFAULT_MEMORY_MB,
                    com.superagent.worker.hub.SandboxSettings.DEFAULT_DISK_GB,
                    com.superagent.worker.hub.SandboxSettings.DEFAULT_MAX_RUNS,
                    com.superagent.worker.hub.SandboxSettings.DEFAULT_COST_PER_HOUR);
        }
        return new com.superagent.api.settings.SandboxSettingsDto(sandboxes.idleStopMinutes(), sandboxes.autoDestroy(),
                sandboxes.destroyAfterDays(), sandboxes.cpus(), sandboxes.memoryMb(), sandboxes.diskGb(),
                sandboxes.maxRuns(), sandboxes.costPerHour());
    }

    /** The isolation policy: the platform's default expected level, and this company's minimum (if any). */
    @GetMapping(ApiPaths.WORKERS + "/isolation")
    public ApiResponse<com.superagent.api.worker.IsolationPolicyDto> isolationPolicy(Authentication auth) {
        requireAdmin(auth);
        return ApiResponse.ok(new com.superagent.api.worker.IsolationPolicyDto(
                isolation == null ? null : isolation.platformDefault(),
                isolation == null ? null : isolation.companyMin()));
    }

    /**
     * Changes the isolation policy: {@code defaultLevel} (the platform's default expected level; operator only) and
     * {@code companyMin} (this company's minimum). A key left out keeps its value; null or blank clears it.
     */
    @PutMapping(ApiPaths.WORKERS + "/isolation")
    public ApiResponse<com.superagent.api.worker.IsolationPolicyDto> updateIsolationPolicy(
            @RequestBody java.util.Map<String, String> body, Authentication auth) {
        requireAdmin(auth);
        if (isolation == null) {
            throw new IllegalStateException("isolation settings are not available");
        }
        if (body != null && body.containsKey("defaultLevel")) {
            if (!operator()) {
                throw new com.superagent.core.error.ForbiddenException("默认隔离级别是平台的设置，由平台运营方管理");
            }
            isolation.setPlatformDefault(body.get("defaultLevel"));
        }
        if (body != null && body.containsKey("companyMin")) {
            isolation.setCompanyMin(body.get("companyMin"));
        }
        return isolationPolicy(auth);
    }

    /** The operator's desired isolation level for this Worker; null or blank: follow the platform default. */
    @PutMapping(ApiPaths.WORKERS + "/{id}/isolation")
    public ApiResponse<WorkerDto> setIsolation(@PathVariable String id, @RequestBody java.util.Map<String, String> body,
                                               Authentication auth) {
        requireAdmin(auth);
        Worker w = workers.setDesiredIsolation(id, body == null ? null : body.get("desiredIsolation"), auth.getName());
        return ApiResponse.ok(dto(w, registry.online().contains(w.id()), true));
    }

    @GetMapping(ApiPaths.WORKERS)
    public ApiResponse<List<WorkerDto>> list(Authentication auth) {
        requireAdmin(auth);
        boolean operator = operator();
        List<String> online = registry.online();
        return ApiResponse.ok(workers.listFor(operator).stream()
                .map(w -> dto(w, online.contains(w.id()), operator)).toList());
    }

    /** Whether this caller may change Workers: only the platform operator. */
    @GetMapping(ApiPaths.WORKERS + "/access")
    public ApiResponse<Map<String, Boolean>> access(Authentication auth) {
        requireAdmin(auth);
        return ApiResponse.ok(Map.of("manageable", operator()));
    }

    /** The registration tokens Workers may register with (never the tokens themselves). */
    @GetMapping(ApiPaths.WORKER_TOKENS)
    public ApiResponse<List<RegistrationTokenDto>> tokens(Authentication auth) {
        requireAdmin(auth);
        return ApiResponse.ok(workers.tokens().stream().map(WorkerController::token).toList());
    }

    /** Another registration token: its plaintext is returned this once. */
    @PostMapping(ApiPaths.WORKER_TOKENS)
    public ApiResponse<NewRegistrationTokenDto> newToken(@RequestBody RegistrationTokenRequest request, Authentication auth) {
        requireAdmin(auth);
        WorkerService.NewToken made = workers.newToken(request.name(), auth.getName());
        return ApiResponse.ok(new NewRegistrationTokenDto(made.token().id(), made.token().name(), made.secret()));
    }

    /** Its name, and whether it's enabled: the token itself can't change (make another one instead). */
    @PutMapping(ApiPaths.WORKER_TOKENS + "/{id}")
    public ApiResponse<RegistrationTokenDto> updateToken(@PathVariable String id,
            @RequestBody RegistrationTokenRequest request, Authentication auth) {
        requireAdmin(auth);
        return ApiResponse.ok(token(workers.updateToken(id, request.name(), request.disabled(), auth.getName())));
    }

    /** Gone: Workers already registered with it keep their credentials. */
    @DeleteMapping(ApiPaths.WORKER_TOKENS + "/{id}")
    public ApiResponse<Void> deleteToken(@PathVariable String id, Authentication auth) {
        requireAdmin(auth);
        workers.deleteToken(id, auth.getName());
        return ApiResponse.ok(null);
    }

    /** Takes no new work; what it runs goes on. */
    @PostMapping(ApiPaths.WORKERS + "/{id}/disable")
    public ApiResponse<Void> disable(@PathVariable String id, Authentication auth) {
        requireAdmin(auth);
        workers.disable(id);
        return ApiResponse.ok(null);
    }

    /** Takes work again. */
    @PostMapping(ApiPaths.WORKERS + "/{id}/enable")
    public ApiResponse<Void> enable(@PathVariable String id, Authentication auth) {
        requireAdmin(auth);
        workers.enable(id);
        return ApiResponse.ok(null);
    }

    /** Off the list; refused while it still runs anything. */
    @DeleteMapping(ApiPaths.WORKERS + "/{id}")
    public ApiResponse<Void> delete(@PathVariable String id, Authentication auth) {
        requireAdmin(auth);
        workers.delete(id);
        return ApiResponse.ok(null);
    }

    private static RegistrationTokenDto token(WorkerService.TokenView t) {
        return new RegistrationTokenDto(t.id(), t.name(), t.disabled(), t.createdBy(), t.createdAt(), t.lastUsedAt());
    }

    /** Whose computer a personal one is: the employee's name in its company. */
    private String owner(Worker w) {
        if (!w.personal() || w.companyId() == null || w.ownerId() == null) {
            return null;
        }
        return com.superagent.core.tenant.TenantContext.call(w.companyId(), () -> users.findById(w.ownerId())
                .map(u -> u.displayName() != null && !u.displayName().isBlank() ? u.displayName() : u.username())
                .orElse(w.ownerId()));
    }

    WorkerDto dto(Worker w, boolean online, boolean manageable) {
        return new WorkerDto(w.id(), w.kind().name(), w.name(), w.state().name(), online, w.isolation(), w.capacity(),
                registry.running(w.id()), w.version(), w.info(), w.lastSeenAt(), w.createdAt(),
                registry.lastBeat(w.id()).filter(h -> h.memoryTotal() != null || h.cpu() != null || h.diskTotal() != null)
                        .map(h -> new WorkerDto.Load(h.cpu(), h.memoryFree(), h.memoryTotal(), h.diskFree(), h.diskTotal(), h.idle()))
                        .orElse(null), w.companyId(), owner(w), manageable, w.desiredIsolation(),
                com.superagent.worker.hub.IsolationSettings.supported(w));
    }

    private static boolean operator() {
        return com.superagent.core.tenant.Company.DEFAULT_ID.equals(
                com.superagent.core.tenant.TenantContext.require());
    }

    private static void requireAdmin(Authentication auth) {
        boolean admin = auth != null && auth.getAuthorities().stream()
                .map(org.springframework.security.core.GrantedAuthority::getAuthority)
                .anyMatch("ROLE_ADMIN"::equals);
        if (!admin) {
            throw new com.superagent.core.error.ForbiddenException("只有管理员可以查看 Worker 列表");
        }
    }
}
