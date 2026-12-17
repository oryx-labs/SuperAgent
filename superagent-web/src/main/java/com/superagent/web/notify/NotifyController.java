package com.superagent.web.notify;

import com.superagent.api.ApiPaths;
import com.superagent.api.ApiResponse;
import com.superagent.api.notify.ChannelDto;
import com.superagent.api.notify.DetectorDto;
import com.superagent.api.notify.NotificationDto;
import com.superagent.api.notify.NotifyRequests;
import com.superagent.api.notify.RouteDto;
import com.superagent.api.notify.SilenceDto;
import com.superagent.core.notify.NotificationKind;
import com.superagent.core.notify.NotificationSeverity;
import com.superagent.core.notify.NotificationStatus;
import com.superagent.notify.NotifyService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Locale;

/** The company's notifications and alerts: records, where they go, and the checks that raise them (admins). */
@RestController
@PreAuthorize("hasRole('ADMIN')")
public class NotifyController {

    private final NotifyService notify;
    private final com.superagent.notify.AlertInboundService inbound;

    public NotifyController(NotifyService notify, com.superagent.notify.AlertInboundService inbound) {
        this.notify = notify;
        this.inbound = inbound;
    }

    // --- records ---

    @GetMapping(ApiPaths.NOTIFICATIONS)
    public ApiResponse<List<NotificationDto>> list(@RequestParam(required = false) String kind,
                                                   @RequestParam(required = false) String severity,
                                                   @RequestParam(required = false) String source,
                                                   @RequestParam(required = false) String status) {
        return ApiResponse.ok(notify.list(enumValue(kind, NotificationKind.class),
                severity == null || severity.isBlank() ? null : NotificationSeverity.of(severity),
                source, enumValue(status, NotificationStatus.class)));
    }

    @GetMapping(ApiPaths.NOTIFICATIONS + "/{id}")
    public ApiResponse<NotificationDto> get(@PathVariable String id) {
        return ApiResponse.ok(notify.get(id));
    }

    @PostMapping(ApiPaths.NOTIFICATIONS + "/deliveries/{id}/retry")
    public ApiResponse<Void> retry(@PathVariable String id) {
        notify.retry(id);
        return ApiResponse.empty();
    }

    /** A person confirms one delivery; a still-firing alert then stops repeating. */
    @PostMapping(ApiPaths.NOTIFICATIONS + "/deliveries/{id}/ack")
    public ApiResponse<Void> ackDelivery(@PathVariable String id) {
        notify.ack(id);
        return ApiResponse.empty();
    }

    /** Confirms every delivery of one notification: one click on its record. */
    @PostMapping(ApiPaths.NOTIFICATIONS + "/{id}/ack")
    public ApiResponse<NotificationDto> ack(@PathVariable String id) {
        return ApiResponse.ok(notify.ackNotification(id));
    }

    // --- channels ---

    @GetMapping(ApiPaths.NOTIFICATIONS + "/channels")
    public ApiResponse<List<ChannelDto>> channels() {
        return ApiResponse.ok(notify.channels());
    }

    @PostMapping(ApiPaths.NOTIFICATIONS + "/channels")
    public ApiResponse<ChannelDto> createChannel(@RequestBody NotifyRequests.Channel request) {
        return ApiResponse.ok(notify.saveChannel(null, request));
    }

    @PutMapping(ApiPaths.NOTIFICATIONS + "/channels/{id}")
    public ApiResponse<ChannelDto> updateChannel(@PathVariable String id, @RequestBody NotifyRequests.Channel request) {
        return ApiResponse.ok(notify.saveChannel(id, request));
    }

    @DeleteMapping(ApiPaths.NOTIFICATIONS + "/channels/{id}")
    public ApiResponse<Void> deleteChannel(@PathVariable String id) {
        notify.deleteChannel(id);
        return ApiResponse.empty();
    }

    @PostMapping(ApiPaths.NOTIFICATIONS + "/channels/{id}/test")
    public ApiResponse<TestResult> testChannel(@PathVariable String id) {
        String error = notify.testChannel(id);
        return ApiResponse.ok(new TestResult(error == null, error));
    }

    // --- routes ---

    @GetMapping(ApiPaths.NOTIFICATIONS + "/routes")
    public ApiResponse<List<RouteDto>> routes() {
        return ApiResponse.ok(notify.routes());
    }

    @PostMapping(ApiPaths.NOTIFICATIONS + "/routes")
    public ApiResponse<RouteDto> createRoute(@RequestBody NotifyRequests.Route request) {
        return ApiResponse.ok(notify.saveRoute(null, request));
    }

    @PutMapping(ApiPaths.NOTIFICATIONS + "/routes/{id}")
    public ApiResponse<RouteDto> updateRoute(@PathVariable String id, @RequestBody NotifyRequests.Route request) {
        return ApiResponse.ok(notify.saveRoute(id, request));
    }

    @DeleteMapping(ApiPaths.NOTIFICATIONS + "/routes/{id}")
    public ApiResponse<Void> deleteRoute(@PathVariable String id) {
        notify.deleteRoute(id);
        return ApiResponse.empty();
    }

    // --- silences ---

    @GetMapping(ApiPaths.NOTIFICATIONS + "/silences")
    public ApiResponse<List<SilenceDto>> silences() {
        return ApiResponse.ok(notify.silences());
    }

    @PostMapping(ApiPaths.NOTIFICATIONS + "/silences")
    public ApiResponse<SilenceDto> createSilence(@RequestBody NotifyRequests.Silence request, Authentication auth) {
        return ApiResponse.ok(notify.addSilence(request, auth.getName()));
    }

    @DeleteMapping(ApiPaths.NOTIFICATIONS + "/silences/{id}")
    public ApiResponse<Void> deleteSilence(@PathVariable String id) {
        notify.deleteSilence(id);
        return ApiResponse.empty();
    }

    // --- detectors ---

    @GetMapping(ApiPaths.NOTIFICATIONS + "/detectors")
    public ApiResponse<List<DetectorDto>> detectors() {
        return ApiResponse.ok(notify.detectors());
    }

    @PutMapping(ApiPaths.NOTIFICATIONS + "/detectors/{key}")
    public ApiResponse<DetectorDto> saveDetector(@PathVariable String key,
                                                 @RequestBody NotifyRequests.Detector request) {
        return ApiResponse.ok(notify.saveDetector(key, request));
    }

    // --- inbound alert tokens ---

    @GetMapping(ApiPaths.NOTIFICATIONS + "/inbound")
    public ApiResponse<List<com.superagent.api.notify.InboundTokenDto>> inboundTokens() {
        return ApiResponse.ok(inbound.list().stream().map(NotifyController::inbound).toList());
    }

    /** The token itself is in this response only; the page shows it once and never reads it back. */
    @PostMapping(ApiPaths.NOTIFICATIONS + "/inbound")
    public ApiResponse<NewInbound> createInbound(@RequestBody NotifyRequests.Inbound request, Authentication auth) {
        com.superagent.notify.AlertInboundService.NewToken created =
                inbound.create(request.name(), auth.getName());
        return ApiResponse.ok(new NewInbound(inbound(created.token()), created.secret()));
    }

    @PutMapping(ApiPaths.NOTIFICATIONS + "/inbound/{id}")
    public ApiResponse<com.superagent.api.notify.InboundTokenDto> updateInbound(
            @PathVariable String id, @RequestBody NotifyRequests.Inbound request) {
        return ApiResponse.ok(inbound(inbound.update(id, request.name(), request.disabled())));
    }

    @DeleteMapping(ApiPaths.NOTIFICATIONS + "/inbound/{id}")
    public ApiResponse<Void> deleteInbound(@PathVariable String id) {
        inbound.delete(id);
        return ApiResponse.empty();
    }

    private static <E extends Enum<E>> E enumValue(String value, Class<E> type) {
        return value == null || value.isBlank() ? null
                : Enum.valueOf(type, value.strip().toUpperCase(Locale.ROOT));
    }

    /** A test send's outcome: {@code ok}, or the channel's refusal. */
    public record TestResult(boolean ok, String error) {
    }

    /** A new inbound address: {@code secret} is the push URL's token, shown this once. */
    public record NewInbound(com.superagent.api.notify.InboundTokenDto token, String secret) {
    }

    private static com.superagent.api.notify.InboundTokenDto inbound(
            com.superagent.notify.AlertInboundService.TokenView v) {
        return new com.superagent.api.notify.InboundTokenDto(v.id(), v.name(), v.disabled(), v.createdBy(),
                v.createdAt(), v.lastUsedAt());
    }
}
