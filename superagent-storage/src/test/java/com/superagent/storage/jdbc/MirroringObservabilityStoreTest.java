package com.superagent.storage.jdbc;

import com.superagent.core.observability.ObsKind;
import com.superagent.core.observability.ObsSpan;
import com.superagent.core.observability.ObsStatus;
import com.superagent.core.observability.ObservabilityStore;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class MirroringObservabilityStoreTest {

    @Test
    void savesToPostgresAndClickHouseAndIgnoresAMirrorFailure() {
        ObservabilityStore primary = mock(ObservabilityStore.class);
        ClickHouseObsMirror mirror = mock(ClickHouseObsMirror.class);
        MirroringObservabilityStore store = new MirroringObservabilityStore(primary, mirror);
        ObsSpan span = new ObsSpan("s1", "task:t1", null, ObsKind.TOOL, "search", null, 1, Instant.now(), null,
                ObsStatus.OK, null, null, null, null, null, null, null, null, Map.of(), 1);

        store.saveSpan(span);
        verify(primary).saveSpan(span);
        verify(mirror).saveSpan(span);

        doThrow(new RuntimeException("clickhouse down")).when(mirror).saveSpan(any());
        assertThatCode(() -> store.saveSpan(span)).doesNotThrowAnyException();
    }
}
