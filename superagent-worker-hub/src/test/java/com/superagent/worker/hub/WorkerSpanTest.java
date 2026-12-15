package com.superagent.worker.hub;

import com.superagent.core.observability.ObsSpan;
import com.superagent.core.observability.ObsStatus;
import com.superagent.core.observability.SpanHandle;
import com.superagent.core.observability.SpanRecorder;
import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.worker.Worker;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WorkerSpanTest {

    @Test
    void aSharedWorkerFilesItsSpanUnderThePlatformCompany() {
        SpanRecorder recorder = mock(SpanRecorder.class);
        SpanHandle handle = mock(SpanHandle.class);
        AtomicReference<String> company = new AtomicReference<>();
        when(recorder.startSpan(any())).thenAnswer(invocation -> {
            company.set(TenantContext.current().orElse(null));
            ObsSpan span = invocation.getArgument(0);
            assertThat(span.traceId()).isEqualTo("worker:w1");
            assertThat(span.name()).isEqualTo("worker.online");
            assertThat(span.attributes()).containsEntry("worker.kind", "SHARED");
            return handle;
        });

        try (WorkerRegistry registry = new WorkerRegistry()) {
            registry.setObservability(recorder);
            Worker shared = new Worker("w1", Worker.Kind.SHARED, "shared", "process", 4, Worker.State.ONLINE,
                    "1.19", "{}", Instant.now(), Instant.now());
            WorkerConnection connection = new WorkerConnection(new WorkerService.Caller(shared),
                    mock(WorkerService.class), registry);
            registry.attach(connection);

            assertThat(company.get()).isEqualTo(Company.DEFAULT_ID);
            verify(handle).end(ObsStatus.OK);
        }
    }
}
