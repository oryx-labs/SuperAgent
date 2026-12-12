package com.superagent.web.channel;

import com.superagent.api.ApiPaths;
import com.superagent.api.ApiResponse;
import com.superagent.api.channel.SaveEmployeeIdentityRequest;
import com.superagent.core.error.ForbiddenException;
import com.superagent.event.channel.EmployeeIdentityService;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Employee-identity sending: administrators record (and revoke) a person's own channel token. */
@RestController
public class ChannelEmployeeIdentityController {

    private final EmployeeIdentityService identities;

    public ChannelEmployeeIdentityController(EmployeeIdentityService identities) {
        this.identities = identities;
    }

    @PutMapping(ApiPaths.ADMIN_CHANNEL_EMPLOYEE_IDENTITY)
    public ApiResponse<Void> save(@RequestBody SaveEmployeeIdentityRequest request, Authentication auth) {
        String actor = requireAdmin(auth);
        if (request == null) {
            throw new IllegalArgumentException("内容要填");
        }
        identities.save(request.owner(), request.channel(), request.externalId(), request.token(), actor);
        return ApiResponse.empty();
    }

    @DeleteMapping(ApiPaths.ADMIN_CHANNEL_EMPLOYEE_IDENTITY)
    public ApiResponse<Void> delete(@RequestParam String owner, @RequestParam String channel, Authentication auth) {
        identities.delete(owner, channel, requireAdmin(auth));
        return ApiResponse.empty();
    }

    private static String requireAdmin(Authentication auth) {
        boolean admin = auth != null && auth.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority).anyMatch("ROLE_ADMIN"::equals);
        if (!admin) {
            throw new ForbiddenException("只有管理员可以管理员工身份授权");
        }
        return auth.getName();
    }
}
