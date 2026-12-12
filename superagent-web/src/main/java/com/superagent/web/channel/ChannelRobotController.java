package com.superagent.web.channel;

import com.superagent.api.ApiPaths;
import com.superagent.api.ApiResponse;
import com.superagent.api.channel.RobotMessageRequest;
import com.superagent.core.error.ForbiddenException;
import com.superagent.event.channel.ChannelRobotService;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

/** Sends one message through a bound chat's group robot (administrators only). */
@RestController
public class ChannelRobotController {

    private final ChannelRobotService robots;

    public ChannelRobotController(ChannelRobotService robots) {
        this.robots = robots;
    }

    @PostMapping(ApiPaths.ADMIN_CHANNEL_ROBOT)
    public ApiResponse<Void> send(@RequestBody RobotMessageRequest request, Authentication auth)
            throws IOException, InterruptedException {
        requireAdmin(auth);
        if (request == null) {
            throw new IllegalArgumentException("消息要填");
        }
        robots.send(request.channel(), request.chatId(), request.text(), Boolean.TRUE.equals(request.markdown()));
        return ApiResponse.empty();
    }

    private static void requireAdmin(Authentication auth) {
        boolean admin = auth != null && auth.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority).anyMatch("ROLE_ADMIN"::equals);
        if (!admin) {
            throw new ForbiddenException("只有管理员可以发群机器人消息");
        }
    }
}
