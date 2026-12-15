package com.superagent.core.observability;

/**
 * A company's A/B experiment on task models: each new task is assigned to A or B by its id, and the router runs it on
 * that variant's model. One row per company; disabled until an administrator saves one.
 */
public record ObsExperimentConfig(String key, boolean enabled, String modelA, String modelB, double shareB) {

    public ObsExperimentConfig {
        key = key == null || key.isBlank() ? "default" : key.strip();
        modelA = modelA == null ? "" : modelA.strip();
        modelB = modelB == null ? "" : modelB.strip();
        shareB = Math.max(0, Math.min(1, shareB));
    }

    public static ObsExperimentConfig disabled() {
        return new ObsExperimentConfig("default", false, "", "", 0.5);
    }

    public boolean runnable() {
        return enabled && !modelA.isEmpty() && !modelB.isEmpty() && !modelA.equals(modelB);
    }
}
