package com.superagent.core.worker;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Isolation levels: weakest to strongest, and what counts as mixing companies. */
class IsolationLevelTest {

    @Test
    void levelsAreOrderedWeakestToStrongest() {
        assertThat(IsolationLevel.rank("none")).isZero();
        assertThat(IsolationLevel.rank("bwrap")).isLessThan(IsolationLevel.rank("docker"));
        assertThat(IsolationLevel.rank("docker")).isLessThan(IsolationLevel.rank("gvisor"));
        assertThat(IsolationLevel.rank("gvisor")).isLessThan(IsolationLevel.rank("microvm"));
        assertThat(IsolationLevel.rank("unknown")).isNegative();
        assertThat(IsolationLevel.rank(null)).isNegative();
    }

    @Test
    void atLeastComparesStrengthAndNoMinimumAlwaysHolds() {
        assertThat(IsolationLevel.atLeast("docker", "bwrap")).isTrue();
        assertThat(IsolationLevel.atLeast("bwrap", "docker")).isFalse();
        assertThat(IsolationLevel.atLeast("gvisor", "gvisor")).isTrue();
        assertThat(IsolationLevel.atLeast("none", null)).isTrue();
        assertThat(IsolationLevel.atLeast("none", "bwrap")).isFalse();
        assertThat(IsolationLevel.atLeast("unknown", "bwrap")).isFalse();
    }

    @Test
    void onlyGvisorAndMicrovmMayMixCompanies() {
        assertThat(IsolationLevel.mixes("gvisor")).isTrue();
        assertThat(IsolationLevel.mixes("microvm")).isTrue();
        assertThat(IsolationLevel.mixes("docker")).isFalse();
        assertThat(IsolationLevel.mixes("bwrap")).isFalse();
        assertThat(IsolationLevel.mixes("none")).isFalse();
    }

    @Test
    void checkNormalisesAndRefusesUnknownValues() {
        assertThat(IsolationLevel.check(" Docker ", true)).isEqualTo("docker");
        assertThat(IsolationLevel.check(null, true)).isNull();
        assertThat(IsolationLevel.check("", true)).isNull();
        assertThatThrownBy(() -> IsolationLevel.check("kata", true)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("隔离级别");
        assertThatThrownBy(() -> IsolationLevel.check(null, false)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void allIsWeakestFirst() {
        assertThat(IsolationLevel.ALL).containsExactly("none", "bwrap", "docker", "gvisor", "microvm");
        assertThat(List.copyOf(IsolationLevel.ALL)).contains("docker");
    }
}
