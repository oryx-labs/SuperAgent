package com.superagent.web.notify;

import com.superagent.api.ApiPaths;
import com.superagent.api.ApiResponse;
import com.superagent.core.error.NotFoundException;
import com.superagent.notify.AlertInboundService;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Where a company's monitoring system pushes alerts. No session: the token in the path names the company, and an
 * unknown or disabled one answers 404, never which. What arrives becomes normal notifications, so routes, silences
 * and channels apply.
 */
@RestController
public class AlertInboundController {

    private final AlertInboundService inbound;

    public AlertInboundController(AlertInboundService inbound) {
        this.inbound = inbound;
    }

    /** Alertmanager's webhook payload, or a flat one ({@code title} / {@code body} / {@code severity}). */
    @PostMapping(ApiPaths.ALERT_INBOUND + "/{token}")
    public ApiResponse<AlertInboundService.Accepted> push(@PathVariable String token,
                                                          @RequestBody(required = false) String body) {
        return inbound.accept(token, body)
                .map(ApiResponse::ok)
                .orElseThrow(() -> new NotFoundException("没有这个告警入站地址"));
    }
}
