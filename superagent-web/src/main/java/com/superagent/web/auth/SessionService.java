package com.superagent.web.auth;

import com.superagent.api.account.SessionDto;
import com.superagent.core.error.ForbiddenException;
import com.superagent.core.error.NotFoundException;
import com.superagent.core.tenant.EmployeeLeft;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.user.PasswordChanged;
import org.springframework.context.event.EventListener;
import org.springframework.security.core.session.SessionInformation;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;

/**
 * The signed-in devices of one person: list them, sign one out, sign out everywhere else. A departure or a password
 * change signs out every device — the old way in no longer works.
 */
@Service
public class SessionService {

    private final SessionRegistry registry;
    private final SessionDirectory directory;

    public SessionService(SessionRegistry registry, SessionDirectory directory) {
        this.registry = registry;
        this.directory = directory;
    }

    public List<SessionDto> list(String userId, String currentSessionId) {
        return directory.of(userId).stream()
                .map(d -> {
                    SessionInformation info = registry.getSessionInformation(d.sessionId());
                    return new SessionDto(d.sessionId(), d.device(), d.ip(), d.loginAt(),
                            info == null || info.getLastRequest() == null ? null : info.getLastRequest().toInstant(),
                            d.sessionId().equals(currentSessionId));
                })
                .sorted(Comparator.comparing(SessionDto::current).reversed()
                        .thenComparing(SessionDto::loginAt, Comparator.reverseOrder()))
                .toList();
    }

    public void revoke(String userId, String sessionId) {
        SessionDirectory.Device device = directory.find(sessionId)
                .orElseThrow(() -> new NotFoundException("没有这个登录"));
        if (!device.userId().equals(userId)) {
            throw new ForbiddenException("只能下线自己的登录");
        }
        expire(sessionId);
    }

    public void revokeOthers(String userId, String keepSessionId) {
        directory.of(userId).stream().filter(d -> !d.sessionId().equals(keepSessionId))
                .forEach(d -> expire(d.sessionId()));
    }

    @EventListener
    public void onLeft(EmployeeLeft left) {
        TenantContext.run(left.companyId(), () -> revokeAll(left.userId()));
    }

    @EventListener
    public void onPasswordChanged(PasswordChanged changed) {
        TenantContext.run(changed.companyId(), () -> revokeAll(changed.userId()));
    }

    @EventListener
    public void onRolesChanged(com.superagent.core.user.RolesChanged changed) {
        TenantContext.run(changed.companyId(), () -> revokeAll(changed.userId()));
    }

    private void revokeAll(String userId) {
        directory.of(userId).forEach(d -> expire(d.sessionId()));
    }

    private void expire(String sessionId) {
        SessionInformation info = registry.getSessionInformation(sessionId);
        if (info != null) {
            info.expireNow(); // the concurrency filter signs it out on its next request
        }
        directory.remove(sessionId);
    }
}
