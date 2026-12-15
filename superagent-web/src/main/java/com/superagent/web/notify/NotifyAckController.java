package com.superagent.web.notify;

import com.superagent.api.ApiPaths;
import com.superagent.api.ApiResponse;
import com.superagent.core.error.NotFoundException;
import com.superagent.core.tenant.TenantContext;
import com.superagent.notify.NotifyService;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Confirmation from the far side of a webhook. The random delivery id is the proof, so no session is needed; the
 * company in the path scopes the lookup. Confirming one delivery confirms the notification, stopping its repeats.
 */
@RestController
public class NotifyAckController {

    private final NotifyService notify;

    public NotifyAckController(NotifyService notify) {
        this.notify = notify;
    }

    @PostMapping(ApiPaths.NOTIFICATIONS + "/ack/{companyId}/{deliveryId}")
    public ApiResponse<Map<String, String>> ack(@PathVariable String companyId, @PathVariable String deliveryId) {
        String notificationId = TenantContext.call(companyId, () -> notify.ackByToken(deliveryId))
                .orElseThrow(() -> new NotFoundException("No such notification delivery: " + deliveryId));
        return ApiResponse.ok(Map.of("notificationId", notificationId));
    }
}
