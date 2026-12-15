package com.superagent.observability;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ObsExperimentServiceTest {

    @Test
    void assignmentIsStableForTheSameKeyAndUnit() {
        ObsExperimentService service = new ObsExperimentService();
        String first = service.assign("routing", "task:1");
        assertThat(service.assign("routing", "task:1")).isEqualTo(first);
        assertThat(first).isIn("a", "b");
    }
}
