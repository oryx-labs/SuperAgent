package com.superagent.api.notify;

import java.util.List;
import java.util.Map;

/** Request bodies for the notification settings page. */
public final class NotifyRequests {

    private NotifyRequests() {
    }

    /**
     * Channel type, display name and target, plus the type's configuration (a robot's platform and signing secret,
     * a webhook's headers and secret, the SMS template). Config is written, never read back.
     */
    public record Channel(String type, String name, String target, Boolean enabled, String minSeverity,
                          Map<String, String> config) {
    }

    public record Route(String name, String kind, String source, String minSeverity, Map<String, String> labels,
                        Boolean enabled, List<String> channelIds, Integer repeatMinutes, Integer groupMinutes,
                        List<String> recipients) {
    }

    public record Silence(String source, Map<String, String> labels, Integer minutes, String reason) {
    }

    public record Detector(Boolean enabled, String thresholdJson, Integer intervalSeconds) {
    }

    /** A push address for inbound alerts: its name, and whether it still accepts pushes. */
    public record Inbound(String name, Boolean disabled) {
    }
}
