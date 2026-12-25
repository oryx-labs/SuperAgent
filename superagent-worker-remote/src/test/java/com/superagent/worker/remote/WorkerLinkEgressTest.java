package com.superagent.worker.remote;

import com.superagent.worker.protocol.Message;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** An egress refusal a Worker reports reaches the control plane off the connection's thread. */
class WorkerLinkEgressTest {

    @Test
    void egressRefusedReachesTheReportHandler() throws Exception {
        WorkerLink link = new WorkerLink("w1");
        CountDownLatch handled = new CountDownLatch(1);
        AtomicReference<String> by = new AtomicReference<>();
        AtomicReference<Message.EgressRefused> got = new AtomicReference<>();
        link.egressReports((worker, company, report) -> {
            by.set(worker);
            got.set(report);
            handled.countDown();
        });

        Message.EgressRefused refused = new Message.EgressRefused(null, "api.unknown-host.io");
        link.receive(refused);

        assertThat(handled.await(5, TimeUnit.SECONDS)).as("handled off the connection thread").isTrue();
        assertThat(by.get()).isEqualTo("w1");
        assertThat(got.get()).isEqualTo(refused);
    }
}
