package com.superagent.web.auth;

import com.superagent.api.account.SessionDto;
import com.superagent.core.error.ForbiddenException;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.user.PasswordChanged;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.session.SessionRegistryImpl;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Devices: listed for their owner, signed out one at a time or all at once, and gone after a password change. */
class SessionServiceTest {

    private final SessionRegistryImpl registry = new SessionRegistryImpl();
    private final SessionDirectory directory = new SessionDirectory();
    private final SessionService service = new SessionService(registry, directory);

    @BeforeEach
    void setUp() {
        TenantContext.set("acme");
        registry.registerNewSession("s1", "u1");
        registry.registerNewSession("s2", "u1");
        directory.record("s1", "u1", "acme", "Chrome macOS", "10.0.0.1");
        directory.record("s2", "u1", "acme", "Safari iOS", "10.0.0.2");
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void listsTheOwnersDevicesAndMarksTheCallingOne() {
        List<SessionDto> rows = service.list("u1", "s1");
        assertThat(rows).hasSize(2);
        assertThat(rows.getFirst().current()).isTrue();
        assertThat(rows.getFirst().device()).isEqualTo("Chrome macOS");
        assertThat(service.list("u2", "s1")).isEmpty();
    }

    @Test
    void signsOneDeviceOutAndOnlyItsOwners() {
        assertThatThrownBy(() -> service.revoke("u2", "s1")).isInstanceOf(ForbiddenException.class);

        service.revoke("u1", "s2");
        assertThat(registry.getSessionInformation("s2").isExpired()).isTrue();
        assertThat(directory.find("s2")).isEmpty();
    }

    @Test
    void aChangeOfRolesSignsOutEveryDevice() {
        service.onRolesChanged(new com.superagent.core.user.RolesChanged("acme", "u1"));
        assertThat(registry.getSessionInformation("s1").isExpired()).isTrue();
        assertThat(registry.getSessionInformation("s2").isExpired()).isTrue();
    }

    @Test
    void aPasswordChangeSignsOutEveryDevice() {
        service.onPasswordChanged(new PasswordChanged("acme", "u1"));
        assertThat(registry.getSessionInformation("s1").isExpired()).isTrue();
        assertThat(registry.getSessionInformation("s2").isExpired()).isTrue();
    }
}
