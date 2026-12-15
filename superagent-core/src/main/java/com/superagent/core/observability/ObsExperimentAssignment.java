package com.superagent.core.observability;

import java.time.Instant;

/** Which variant a task was put in when its model was chosen, so its spans can be compared later. */
public record ObsExperimentAssignment(String taskId, String key, String variant, String model, Instant createdAt) {
}
