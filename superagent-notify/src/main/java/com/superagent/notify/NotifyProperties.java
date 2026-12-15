package com.superagent.notify;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** Delivery engine settings; per-cutover, not per company (every company still uses its own channels). */
@Component
@ConfigurationProperties(prefix = "superagent.notify")
public class NotifyProperties {

    /** Off turns the delivery worker and detectors off; recorded notifications stay visible. */
    private boolean enabled = true;

    /** How often pending deliveries are looked at, in milliseconds. */
    private long pollMs = 5_000;

    /** Tries per delivery before it is marked failed and left for a person to retry from the page. */
    private int maxAttempts = 6;

    /** How long sent notifications are kept. */
    private int retentionDays = 180;

    /** Detectors look often; each one still honours its own interval. */
    private long detectorMs = 60_000;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public long getPollMs() {
        return pollMs;
    }

    public void setPollMs(long pollMs) {
        this.pollMs = pollMs;
    }

    public int getMaxAttempts() {
        return maxAttempts;
    }

    public void setMaxAttempts(int maxAttempts) {
        this.maxAttempts = maxAttempts;
    }

    public int getRetentionDays() {
        return retentionDays;
    }

    public void setRetentionDays(int retentionDays) {
        this.retentionDays = retentionDays;
    }

    public long getDetectorMs() {
        return detectorMs;
    }

    public void setDetectorMs(long detectorMs) {
        this.detectorMs = detectorMs;
    }
}
