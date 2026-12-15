package com.superagent.observability;

import com.superagent.api.observability.ObsSloUpdateDto;
import com.superagent.api.observability.ObsSummaryDto;
import com.superagent.core.observability.ObsSlo;
import com.superagent.core.observability.ObservabilityStore;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ObsSloServiceTest {

    private final ObservabilityStore store = mock(ObservabilityStore.class);
    private final ObsQueryService query = mock(ObsQueryService.class);
    private final ObsSloService service = new ObsSloService(store, query);

    @Test
    void healthyWhenSuccessAndLatencyMeetTheTarget() {
        given(new ObsSlo("默认", 7, 0.9, 1_000, true), summary(10, 0.92, 500));

        assertThat(service.status().status()).isEqualTo("healthy");
        assertThat(service.status().errorBudgetRemaining()).isCloseTo(0.2, within(1e-9));
    }

    @Test
    void atRiskWhenOnlyOneTargetIsMissed() {
        given(new ObsSlo("默认", 7, 0.9, 1_000, true), summary(10, 0.8, 500));
        assertThat(service.status().status()).isEqualTo("at_risk");
    }

    @Test
    void breachWhenBothTargetsAreMissed() {
        given(new ObsSlo("默认", 7, 0.9, 1_000, true), summary(10, 0.8, 2_000));
        var dto = service.status();
        assertThat(dto.status()).isEqualTo("breach");
        assertThat(dto.errorBudgetRemaining()).isNegative();
    }

    @Test
    void offAndNoDataAreDistinct() {
        given(new ObsSlo("默认", 7, 0.9, 1_000, false), summary(10, 0.5, 2_000));
        assertThat(service.status().status()).isEqualTo("off");

        given(new ObsSlo("默认", 7, 0.9, 1_000, true), summary(0, 0, 0));
        assertThat(service.status().status()).isEqualTo("no_data");
    }

    @Test
    void updateSavesTheTargetAndReturnsTheFreshState() {
        when(store.findSlo()).thenReturn(Optional.empty());
        when(query.summary(any(), any(), isNull())).thenReturn(summary(1, 1, 100));

        var dto = service.update(new ObsSloUpdateDto("发布", 30, 0.99, 60_000, true));

        verify(store).saveSlo(any());
        assertThat(dto.windowDays()).isEqualTo(30);
        assertThat(dto.targetSuccessRate()).isEqualTo(0.99);
    }

    private void given(ObsSlo slo, ObsSummaryDto summary) {
        when(store.findSlo()).thenReturn(Optional.of(slo));
        when(query.summary(any(), any(), isNull())).thenReturn(summary);
    }

    private static ObsSummaryDto summary(int traces, double successRate, long p95Ms) {
        Instant now = Instant.now();
        return new ObsSummaryDto(now.minusSeconds(3600), now, traces, (int) Math.round(traces * successRate), 0, 0,
                successRate, 1, 10, 20, p95Ms, false, 0);
    }
}
