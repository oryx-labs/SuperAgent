package com.superagent.web.permission;

import com.superagent.api.permission.PermissionDtos;
import com.superagent.core.error.ForbiddenException;
import com.superagent.core.org.OrgStore;
import com.superagent.core.user.UserStore;
import com.superagent.permission.PermissionAdminService;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/** Every permission endpoint refuses anyone but an administrator, whatever the path rules say. */
class PermissionControllerTest {

    @Test
    void aMemberOrAnonymousCallerIsRefusedEverywhere() {
        PermissionAdminService admin = mock(PermissionAdminService.class);
        PermissionController controller = new PermissionController(admin, mock(UserStore.class), mock(OrgStore.class));
        Authentication member = new UsernamePasswordAuthenticationToken("bob", null,
                List.of(new SimpleGrantedAuthority("ROLE_USER")));
        for (Authentication auth : new Authentication[]{member, null}) {
            assertThatThrownBy(() -> controller.provider(auth)).isInstanceOf(ForbiddenException.class);
            assertThatThrownBy(() -> controller.saveProvider(new PermissionDtos.ProviderUpdate("BUILTIN", List.of(),
                    null, null, null, null, null, null, null), auth)).isInstanceOf(ForbiddenException.class);
            assertThatThrownBy(() -> controller.testProvider(auth)).isInstanceOf(ForbiddenException.class);
            assertThatThrownBy(() -> controller.resourceTypes(auth)).isInstanceOf(ForbiddenException.class);
            assertThatThrownBy(() -> controller.rules(auth)).isInstanceOf(ForbiddenException.class);
            assertThatThrownBy(() -> controller.create(new PermissionDtos.RuleInput("t", "*", "*", "ALL", "",
                    "allow"), auth)).isInstanceOf(ForbiddenException.class);
            assertThatThrownBy(() -> controller.update("r1", new PermissionDtos.RuleInput("t", "*", "*", "ALL", "",
                    "allow"), auth)).isInstanceOf(ForbiddenException.class);
            assertThatThrownBy(() -> controller.delete("r1", auth)).isInstanceOf(ForbiddenException.class);
            assertThatThrownBy(() -> controller.check(new PermissionDtos.CheckRequest("u1", null, "t", "x", "invoke",
                    Map.of()), auth)).isInstanceOf(ForbiddenException.class);
        }
        verifyNoInteractions(admin);
    }
}
