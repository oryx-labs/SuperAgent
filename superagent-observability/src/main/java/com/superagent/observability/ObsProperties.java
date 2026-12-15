package com.superagent.observability;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * How this server records (its queue, its sampling): about the process, not any company. What a company decides —
 * alert thresholds, where its traces go, how long they are kept — is in {@link ObsCompanySettings}.
 */
@Component
@ConfigurationProperties(prefix = "superagent.observability")
public class ObsProperties {

    private boolean enabled = true;
    private int queueSize = 10_000;
    private int batchSize = 500;
    /** Tool / MCP / HTTP spans are sampled; tasks, models, errors and slow spans are always kept. */
    private double toolSampleRate = 0.1;
    /** Queue fill above this share starts reducing the tool sample rate, so telemetry never crowds out the run. */
    private double samplePressure = 0.8;
    private long slowMs = 3_000;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getQueueSize() {
        return queueSize;
    }

    public void setQueueSize(int queueSize) {
        this.queueSize = queueSize;
    }

    public int getBatchSize() {
        return batchSize;
    }

    public void setBatchSize(int batchSize) {
        this.batchSize = batchSize;
    }

    public double getToolSampleRate() {
        return toolSampleRate;
    }

    public void setToolSampleRate(double toolSampleRate) {
        this.toolSampleRate = toolSampleRate;
    }

    public double getSamplePressure() {
        return samplePressure;
    }

    public void setSamplePressure(double samplePressure) {
        this.samplePressure = samplePressure;
    }

    public long getSlowMs() {
        return slowMs;
    }

    public void setSlowMs(long slowMs) {
        this.slowMs = slowMs;
    }
}
