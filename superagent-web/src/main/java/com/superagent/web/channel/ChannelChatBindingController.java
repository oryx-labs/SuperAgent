package com.superagent.web.channel;

import com.superagent.api.ApiPaths;
import com.superagent.api.ApiResponse;
import com.superagent.api.channel.SaveChatBindingRequest;
import com.superagent.core.channel.ChannelChatBinding;
import com.superagent.event.channel.ChannelChatBindingService;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Which project a chat feeds; administrators bind and unbind (project owners do it from the project page). */
@RestController
public class ChannelChatBindingController {

    private final ChannelChatBindingService bindings;

    public ChannelChatBindingController(ChannelChatBindingService bindings) {
        this.bindings = bindings;
    }

    @PutMapping(ApiPaths.ADMIN_CHAT_BINDINGS)
    public ApiResponse<ChannelChatBinding> bind(@RequestBody SaveChatBindingRequest request, Authentication auth) {
        ChannelChatBinding binding = bindings.bind(request.channel(), request.chatId(), request.projectId(),
                auth.getName());
        if (request.robotWebhook() != null && !request.robotWebhook().isBlank()) {
            binding = bindings.setRobotWebhook(request.channel(), request.chatId(), request.robotWebhook());
        }
        return ApiResponse.ok(binding);
    }

    @DeleteMapping(ApiPaths.ADMIN_CHAT_BINDINGS)
    public ApiResponse<Void> unbind(@RequestParam String channel, @RequestParam String chatId) {
        bindings.unbind(channel, chatId);
        return ApiResponse.empty();
    }

    @GetMapping(ApiPaths.ADMIN_CHAT_BINDINGS)
    public ApiResponse<List<ChannelChatBinding>> list(@RequestParam(required = false) String projectId) {
        return ApiResponse.ok(projectId == null || projectId.isBlank()
                ? bindings.list() : bindings.byProject(projectId));
    }
}
