package com.superagent.observability;

import com.superagent.core.notice.NoticeEvents;
import com.superagent.core.observability.ObsKind;
import com.superagent.core.observability.ObsSpan;
import com.superagent.core.observability.ObservabilityStore;
import com.superagent.core.observability.SpanRecorder;
import com.superagent.core.task.TaskStore;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ObsTaskListenerTest {

    @Test
    void aTaskAnnouncedAsPendingTwiceHasOneQueueSpan() {
        TaskStore tasks = mock(TaskStore.class);
        ObservabilityStore store = mock(ObservabilityStore.class);
        SpanRecorder recorder = mock(SpanRecorder.class);
        when(tasks.findTask(any())).thenReturn(Optional.empty());
        when(store.findTrace(any())).thenReturn(Optional.empty());
        when(recorder.startTrace(any())).thenAnswer(i -> SpanRecorder.noop().startTrace(i.getArgument(0)));
        when(recorder.startSpan(any())).thenAnswer(i -> SpanRecorder.noop().startSpan(i.getArgument(0)));
        ObsTaskListener listener = new ObsTaskListener(tasks, store, recorder);

        NoticeEvents.TaskStatusChanged pending = new NoticeEvents.TaskStatusChanged("t1", "ada", "写周报", "web_chat",
                "pending", null, null, null, false);
        listener.onTask(pending);
        listener.onTask(pending);

        ArgumentCaptor<ObsSpan> spans = ArgumentCaptor.forClass(ObsSpan.class);
        verify(recorder, atLeastOnce()).startSpan(spans.capture());
        assertThat(spans.getAllValues()).filteredOn(s -> s.kind() == ObsKind.QUEUE).hasSize(1);
    }
}
