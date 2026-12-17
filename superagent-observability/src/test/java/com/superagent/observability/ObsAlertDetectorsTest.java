package com.superagent.observability;

import com.superagent.api.observability.ObsSummaryDto;
import com.superagent.core.notify.NotificationMessage;
import com.superagent.core.notify.NotificationPublisher;
import com.superagent.core.observability.ObsModelCall;
import com.superagent.core.observability.ObsStatus;
import com.superagent.core.observability.ObservabilityStore;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ObsAlertDetectorsTest {

    private final ObsQueryService query = mock(ObsQueryService.class);
    private final NotificationPublisher publisher = mock(NotificationPublisher.class);
    private final ObsSettingsService settings = mock(ObsSettingsService.class);
    private final ObservabilityStore store = mock(ObservabilityStore.class);
    private final com.superagent.core.observability.ObsStatsStore stats =
            mock(com.superagent.core.observability.ObsStatsStore.class);
    private final ObsAlertDetectors detectors = new ObsAlertDetectors(query, null, publisher, new ObsProperties(),
            settings, store, stats);

    @Test
    void aSlowerDayThanTheWeekBeforeRaisesALatencyAlert() {
        when(settings.current()).thenReturn(settings(1.5, 0));
        when(query.summary(any(), any(), isNull())).thenReturn(summary(30, 9_000), summary(200, 4_000));

        TenantContext.run("acme", detectors::evaluate);

        ArgumentCaptor<NotificationMessage> sent = ArgumentCaptor.forClass(NotificationMessage.class);
        verify(publisher).publish(sent.capture());
        assertThat(sent.getValue().toString()).contains("obs:latency");
    }

    @Test
    void aProviderFailingMostCallsRaisesAnAlertAndAHealthyOneIsResolved() {
        when(settings.current()).thenReturn(settings(0, 0.5));
        when(stats.models(any(), any())).thenReturn(List.of(
                new com.superagent.core.observability.ObsStatsStore.ModelRow("m", "deepseek", 7, 0, 0, 0, 0, 0, 6, 10, 10),
                new com.superagent.core.observability.ObsStatsStore.ModelRow("m", "anthropic", 6, 0, 0, 0, 0, 0, 0, 10, 10)));
        List<ObsModelCall> calls = new ArrayList<>();
        for (int i = 0; i < 6; i++) calls.add(call("deepseek", ObsStatus.ERROR));
        when(store.modelCallsBetween(any(), any(), anyInt())).thenReturn(calls);

        TenantContext.run("acme", detectors::evaluate);

        ArgumentCaptor<NotificationMessage> sent = ArgumentCaptor.forClass(NotificationMessage.class);
        verify(publisher).publish(sent.capture());
        assertThat(sent.getValue().toString()).contains("obs:provider:deepseek", "timeout");
        verify(publisher).resolve(eq("obs:provider:anthropic"), anyString());
        verify(publisher, never()).resolve(eq("obs:provider:deepseek"), anyString());
    }

    private static ObsCompanySettings settings(double latency, double provider) {
        return new ObsCompanySettings(0, 0, 0, 0, 20, latency, provider, false, "", Map.of(), 30, 396);
    }

    /** Alerts off except the linked quality drop. */
    private static ObsCompanySettings linked(double drop) {
        return new ObsCompanySettings(0, 0, 0, 0, 20, 0, 0, false, "", Map.of(), 30, 396, 0, 0, drop);
    }

    @Test
    void aQualityDropWhileWhatASuccessCostsMovesIsOneLinkedAlert() {
        when(settings.current()).thenReturn(linked(0.10));
        // The week before: 40 of 40 done at $3 each; the last day: 36 of 40 done at $2 each.
        when(stats.flowBaseline(any(), any())).thenReturn(
                List.of(new com.superagent.core.observability.ObsStatsStore.FlowBaselineRow("coding", 40, 40, 0, 0,
                        120, 1_000, 6.0)),
                List.of(new com.superagent.core.observability.ObsStatsStore.FlowBaselineRow("coding", 40, 36, 4, 0,
                        72, 1_000, 4.0)));

        TenantContext.run("acme", detectors::evaluate);

        ArgumentCaptor<NotificationMessage> sent = ArgumentCaptor.forClass(NotificationMessage.class);
        verify(publisher).publish(sent.capture());
        assertThat(sent.getValue().toString())
                .contains("成功率从 100% 降到 90%", "下降 33%");
        assertThat(sent.getValue().fingerprint()).isEqualTo("obs:quality-cost:coding");
    }

    @Test
    void aQualityDropOnItsOwnIsNotLinkedToCost() {
        when(settings.current()).thenReturn(linked(0.10));
        // Both sides cost $3 a success: the drop is real, but nothing about cost changed.
        when(stats.flowBaseline(any(), any())).thenReturn(
                List.of(new com.superagent.core.observability.ObsStatsStore.FlowBaselineRow("coding", 40, 40, 0, 0,
                        120, 1_000, 6.0)),
                List.of(new com.superagent.core.observability.ObsStatsStore.FlowBaselineRow("coding", 40, 36, 4, 0,
                        108, 1_000, 6.0)));

        TenantContext.run("acme", detectors::evaluate);

        verify(publisher, never()).publish(any());
        verify(publisher).resolve(eq("obs:quality-cost:coding"), anyString());
    }

    private static ObsSummaryDto summary(int traces, long p95) {
        Instant now = Instant.now();
        return new ObsSummaryDto(now, now, traces, traces, 0, 0, 1, 0, 0, 0, p95, false, 0);
    }

    private static ObsModelCall call(String provider, ObsStatus status) {
        return new ObsModelCall(UUID.randomUUID().toString(), "task:x", null, "m", provider, Map.of(), 1, 1, 0, 0, 0,
                null, 10, status, status == ObsStatus.ERROR ? "timeout" : null, Instant.now());
    }

    @Test
    void aDayCostingFarMoreThanTheWeekAndACostlyTaskRaiseAlerts() {
        when(settings.current()).thenReturn(new ObsCompanySettings(0, 2, 10, 0, 20, 0, 0, false, "", Map.of(), 30, 396));
        when(stats.calls(any(), any(), org.mockito.ArgumentMatchers.isNull())).thenReturn(
                new com.superagent.core.observability.ObsStatsStore.CallTotals(10, 30, 0, 0),   // the last day
                new com.superagent.core.observability.ObsStatsStore.CallTotals(70, 70, 0, 0));  // the 7 days before
        when(stats.costlyTasks(any(), any(), org.mockito.ArgumentMatchers.eq(10.0), anyInt())).thenReturn(List.of(
                new com.superagent.core.observability.ObsStatsStore.TaskCost("task:t1", "大任务", 12)));

        TenantContext.run("acme", detectors::evaluate);

        ArgumentCaptor<NotificationMessage> sent = ArgumentCaptor.forClass(NotificationMessage.class);
        verify(publisher, org.mockito.Mockito.times(2)).publish(sent.capture());
        assertThat(sent.getAllValues()).extracting(NotificationMessage::fingerprint)
                .containsExactly("obs:cost-rise", "obs:task-cost:task:t1");
    }
}
