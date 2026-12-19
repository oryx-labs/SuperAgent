package com.superagent.worker.remote;

import com.superagent.worker.protocol.Message;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** What a Worker's model gateway reports on its own reaches the control plane, the end of a call included. */
class WorkerLinkGatewayTest {

    @Test
    void gatewayCallEndReachesTheAskHandler() throws Exception {
        WorkerLink link = new WorkerLink("w1");
        CountDownLatch handled = new CountDownLatch(1);
        AtomicReference<String> askedBy = new AtomicReference<>();
        AtomicReference<Message> asked = new AtomicReference<>();
        link.asks((worker, ask) -> {
            askedBy.set(worker);
            asked.set(ask);
            handled.countDown();
            return null;
        });

        Message.GatewayCallEnd end = new Message.GatewayCallEnd("tok-1", "call-1");
        link.receive(end);

        assertThat(handled.await(5, TimeUnit.SECONDS)).as("handled off the connection thread").isTrue();
        assertThat(askedBy.get()).isEqualTo("w1");
        assertThat(asked.get()).isEqualTo(end);
    }
}
