package com.superagent.web.channel;

import com.superagent.api.ApiPaths;
import com.superagent.api.ApiResponse;
import com.superagent.api.channel.RejectOutboundRequest;
import com.superagent.api.channel.SaveOutboundRequest;
import com.superagent.core.channel.ChannelOutboxMessage;
import com.superagent.core.channel.ChannelSendOrigin;
import com.superagent.core.error.ForbiddenException;
import com.superagent.event.channel.ChannelOutboxService;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashSet;
import java.util.List;

/**
 * Proactive sends: a message an agent wants to put on a channel waits here for an administrator's approval, and an
 * administrator can send directly (with Files attachments).
 */
@RestController
public class ChannelOutboxController {

    private final ChannelOutboxService outbox;

    public ChannelOutboxController(ChannelOutboxService outbox) {
        this.outbox = outbox;
    }

    @GetMapping(ApiPaths.ADMIN_CHANNEL_APPROVALS)
    public ApiResponse<List<ChannelOutboxMessage>> approvals(Authentication auth) {
        requireAdmin(auth);
        return ApiResponse.ok(outbox.proposed(200));
    }

    @PutMapping(ApiPaths.ADMIN_CHANNEL_APPROVALS + "/{id}/approve")
    public ApiResponse<ChannelOutboxMessage> approve(@PathVariable String id, Authentication auth) {
        requireAdmin(auth);
        return ApiResponse.ok(outbox.approve(id));
    }

    @PutMapping(ApiPaths.ADMIN_CHANNEL_APPROVALS + "/{id}/reject")
    public ApiResponse<ChannelOutboxMessage> reject(@PathVariable String id,
                                                    @RequestBody(required = false) RejectOutboundRequest request,
                                                    Authentication auth) {
        requireAdmin(auth);
        return ApiResponse.ok(outbox.reject(id, request == null ? null : request.reason()));
    }

    @PostMapping(ApiPaths.ADMIN_CHANNEL_SEND)
    public ApiResponse<ChannelOutboxMessage> send(@RequestBody SaveOutboundRequest request, Authentication auth) {
        requireAdmin(auth);
        if (request == null || blank(request.owner()) || blank(request.channel())) {
            throw new IllegalArgumentException("要指定收件人和渠道");
        }
        if (blank(request.text()) && (request.attachments() == null || request.attachments().isEmpty())) {
            throw new IllegalArgumentException("消息内容或附件至少有一个");
        }
        String attachments = request.attachments() == null ? null : String.join(",",
                new LinkedHashSet<>(request.attachments().stream()
                        .filter(a -> !blank(a)).map(String::strip).toList()));
        String senderIdentity = blank(request.senderIdentity()) ? ChannelOutboxMessage.BOT
                : request.senderIdentity().strip();
        String requested = blank(request.format()) ? ChannelOutboxMessage.TEXT : request.format().strip().toLowerCase();
        String format = ChannelOutboxMessage.MARKDOWN.equals(requested) || ChannelOutboxMessage.CARD.equals(requested)
                ? requested : ChannelOutboxMessage.TEXT;
        ChannelOutboxMessage message = outbox.enqueue(request.owner().strip(), request.channel().strip(),
                request.text() == null ? "" : request.text(), ChannelSendOrigin.PROACTIVE, true, null,
                format, senderIdentity, blank(attachments) ? null : attachments,
                blank(request.destination()) ? null : request.destination().strip());
        return ApiResponse.ok(message);
    }

    /** The route is under /api/v1/admin (security config) and says so again here. */
    private static void requireAdmin(Authentication auth) {
        boolean admin = auth != null && auth.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority).anyMatch("ROLE_ADMIN"::equals);
        if (!admin) {
            throw new ForbiddenException("只有管理员可以审批或直接发送消息");
        }
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
