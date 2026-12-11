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

/** The platform's Workers, for the platform operator's admins (the service checks). */
@RestController
public class WorkerController {

    private final WorkerService workers;
    private final WorkerRegistry registry;
    private final com.superagent.core.user.UserStore users;

    public WorkerController(WorkerService workers, WorkerRegistry registry, com.superagent.core.user.UserStore users) {
        this.workers = workers;
        this.registry = registry;
        this.users = users;
    }

    @GetMapping(ApiPaths.WORKERS)
    public ApiResponse<List<WorkerDto>> list() {
        List<String> online = registry.online();
        return ApiResponse.ok(workers.list().stream().map(w -> dto(w, online.contains(w.id()))).toList());
    }

    /** The registration tokens Workers may register with (never the tokens themselves). */
    @GetMapping(ApiPaths.WORKER_TOKENS)
    public ApiResponse<List<RegistrationTokenDto>> tokens() {
        return ApiResponse.ok(workers.tokens().stream().map(WorkerController::token).toList());
    }

    /** Another registration token: its plaintext is returned this once. */
    @PostMapping(ApiPaths.WORKER_TOKENS)
    public ApiResponse<NewRegistrationTokenDto> newToken(@RequestBody RegistrationTokenRequest request, Authentication auth) {
        WorkerService.NewToken made = workers.newToken(request.name(), auth.getName());
        return ApiResponse.ok(new NewRegistrationTokenDto(made.token().id(), made.token().name(), made.secret()));
    }

    /** Its name, and whether it's enabled: the token itself can't change (make another one instead). */
    @PutMapping(ApiPaths.WORKER_TOKENS + "/{id}")
    public ApiResponse<RegistrationTokenDto> updateToken(@PathVariable String id,
            @RequestBody RegistrationTokenRequest request) {
        return ApiResponse.ok(token(workers.updateToken(id, request.name(), request.disabled())));
    }

    /** Gone: Workers already registered with it keep their credentials. */
    @DeleteMapping(ApiPaths.WORKER_TOKENS + "/{id}")
    public ApiResponse<Void> deleteToken(@PathVariable String id) {
        workers.deleteToken(id);
        return ApiResponse.ok(null);
    }

    /** Takes no new work; what it runs goes on. */
    @PostMapping(ApiPaths.WORKERS + "/{id}/disable")
    public ApiResponse<Void> disable(@PathVariable String id) {
        workers.disable(id);
        return ApiResponse.ok(null);
    }

    /** Takes work again. */
    @PostMapping(ApiPaths.WORKERS + "/{id}/enable")
    public ApiResponse<Void> enable(@PathVariable String id) {
        workers.enable(id);
        return ApiResponse.ok(null);
    }

    /** Off the list; refused while it still runs anything. */
    @DeleteMapping(ApiPaths.WORKERS + "/{id}")
    public ApiResponse<Void> delete(@PathVariable String id) {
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

    WorkerDto dto(Worker w, boolean online) {
        return new WorkerDto(w.id(), w.kind().name(), w.name(), w.state().name(), online, w.isolation(), w.capacity(),
                registry.running(w.id()), w.version(), w.info(), w.lastSeenAt(), w.createdAt(),
                registry.lastBeat(w.id()).filter(h -> h.memoryTotal() != null || h.cpu() != null || h.diskTotal() != null)
                        .map(h -> new WorkerDto.Load(h.cpu(), h.memoryFree(), h.memoryTotal(), h.diskFree(), h.diskTotal(), h.idle()))
                        .orElse(null), w.companyId(), owner(w));
    }
}
