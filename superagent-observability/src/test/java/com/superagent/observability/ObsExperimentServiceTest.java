package com.superagent.observability;

import com.superagent.api.observability.ObsExperimentRowDto;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ObsExperimentServiceTest {

    @Test
    void assignmentIsStableForTheSameKeyAndUnit() {
        ObsExperimentService service = new ObsExperimentService();
        String first = service.assign("routing", "task:1");
        assertThat(service.assign("routing", "task:1")).isEqualTo(first);
        assertThat(first).isIn("a", "b");
    }

    @Test
    void theCheaperVariantWinsOnlyWithEnoughRuns() {
        ObsExperimentService service = new ObsExperimentService();

        assertThat(service.verdicts(List.of(row("a", "haiku", 5, 5, 0, 5.0, 0), row("b", "opus", 5, 5, 0, 10.0, 0))))
                .singleElement().satisfies(v -> {
                    assertThat(v.verdict()).isEqualTo("INSUFFICIENT");
                    assertThat(v.reasons()).containsExactly("THIN_SAMPLES");
                });

        assertThat(service.verdicts(List.of(row("a", "haiku", 12, 12, 0, 24.0, 0),
                row("b", "opus", 12, 12, 0, 48.0, 0))))
                .singleElement().satisfies(v -> {
                    assertThat(v.verdict()).isEqualTo("A_WINS");
                    assertThat(v.winnerModel()).isEqualTo("haiku");
                    assertThat(v.aPerSuccessUsd()).isCloseTo(2.0, org.assertj.core.api.Assertions.within(1e-9));
                });
    }

    @Test
    void aCheapVariantThatFailsMoreIsAQualityRiskAndACloseDifferenceIsATie() {
        ObsExperimentService service = new ObsExperimentService();
        var risky = service.verdicts(List.of(row("a", "haiku", 20, 14, 6, 28.0, 0.3),
                row("b", "opus", 20, 20, 0, 60.0, 0)));
        assertThat(risky).singleElement().satisfies(v -> {
            assertThat(v.verdict()).isEqualTo("QUALITY_RISK");
            assertThat(v.winnerVariant()).isEqualTo("a");
            assertThat(v.reasons()).containsExactly("QUALITY_REGRESSION");
        });

        var tie = service.verdicts(List.of(row("a", "haiku", 20, 20, 0, 21.0, 0),
                row("b", "opus", 20, 20, 0, 22.0, 0)));
        assertThat(tie).singleElement().satisfies(v -> {
            assertThat(v.verdict()).isEqualTo("TIE");
            assertThat(v.reasons()).containsExactly("SAME_COST");
        });
    }

    /** One variant's cohort: {@code done + failed} need not equal {@code runs} (stopped runs count as neither). */
    private static ObsExperimentRowDto row(String variant, String model, int runs, int done, int failed, double cost,
                                           double errorRate) {
        return new ObsExperimentRowDto("routing", variant, model, runs, done, failed, cost, errorRate, 1_000);
    }
}
