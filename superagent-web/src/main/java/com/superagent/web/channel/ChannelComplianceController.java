package com.superagent.web.channel;

import com.superagent.api.ApiPaths;
import com.superagent.api.ApiResponse;
import com.superagent.api.channel.ChannelExportDto;
import com.superagent.api.channel.SaveRetentionRequest;
import com.superagent.core.error.ForbiddenException;
import com.superagent.core.inbox.InboxEvent;
import com.superagent.event.channel.ChannelComplianceService;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

/** Compliance: retention and an audited export of received messages (administrators only). */
@RestController
public class ChannelComplianceController {

    private final ChannelComplianceService compliance;

    public ChannelComplianceController(ChannelComplianceService compliance) {
        this.compliance = compliance;
    }

    @GetMapping(ApiPaths.ADMIN_CHANNEL_RETENTION)
    public ApiResponse<Integer> retention(Authentication auth) {
        requireAdmin(auth);
        return ApiResponse.ok(compliance.retentionDays());
    }

    @PutMapping(ApiPaths.ADMIN_CHANNEL_RETENTION)
    public ApiResponse<Integer> saveRetention(@RequestBody SaveRetentionRequest request, Authentication auth) {
        String actor = requireAdmin(auth);
        if (request == null || request.days() == null) {
            throw new IllegalArgumentException("保留天数要填");
        }
        return ApiResponse.ok(compliance.setRetentionDays(request.days(), actor));
    }

    @GetMapping(ApiPaths.ADMIN_CHANNEL_EXPORT)
    public ApiResponse<List<ChannelExportDto>> export(@RequestParam String from, @RequestParam String to,
                                                      @RequestParam(required = false) String owner,
                                                      @RequestParam(defaultValue = "1000") int limit,
                                                      Authentication auth) {
        String actor = requireAdmin(auth);
        List<InboxEvent> events = compliance.export(parse(from), parse(to), owner, limit, actor);
        return ApiResponse.ok(events.stream().map(e -> new ChannelExportDto(e.id(), e.owner(), e.source(),
                e.chatName(), e.chatType(), e.senderName(), e.text(), e.projectId(), e.occurredAt(),
                e.receivedAt())).toList());
    }

    /**
     * The route is under /api/v1/admin (security config) and says so again here: message content is the company's,
     * and the export is the one place it leaves the platform.
     */
    private static String requireAdmin(Authentication auth) {
        boolean admin = auth != null && auth.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority).anyMatch("ROLE_ADMIN"::equals);
        if (!admin) {
            throw new ForbiddenException("只有管理员可以查看保留期或导出消息");
        }
        return auth.getName();
    }

    private static Instant parse(String value) {
        try {
            return Instant.parse(value);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("时间要写成 ISO-8601，例如 2026-01-31T00:00:00Z");
        }
    }
}
