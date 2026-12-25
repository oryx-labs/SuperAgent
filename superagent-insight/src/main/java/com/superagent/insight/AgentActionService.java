package com.superagent.insight;

import com.superagent.core.security.AgentAction;
import com.superagent.core.security.AgentActionRecorder;
import com.superagent.core.security.AgentActionStore;
import com.superagent.core.tenant.TenantContext;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Records agent actions asynchronously so a slow or full store never slows a run: calls queue a row and a daemon
 * thread writes them in the current company's tenant. A full queue drops the row and counts the drop (shown in the
 * security analytics footer).
 */
@Service
public class AgentActionService implements AgentActionRecorder {

    private static final Logger log = LoggerFactory.getLogger(AgentActionService.class);
    private static final int CAPACITY = 10_000;
    private static final int BATCH = 200;

    private record Queued(String company, AgentAction action) {
    }

    private final AgentActionStore store;
    private final BlockingQueue<Queued> queue = new ArrayBlockingQueue<>(CAPACITY);
    private final AtomicLong dropped = new AtomicLong();
    private final Thread writer;
    private volatile boolean running = true;

    public AgentActionService(AgentActionStore store) {
        this.store = store;
        this.writer = new Thread(this::drain, "agent-action-writer");
        this.writer.setDaemon(true);
        this.writer.start();
    }

    @Override
    public void record(AgentAction action) {
        if (action == null) {
            return;
        }
        String company;
        try {
            company = TenantContext.require();
        } catch (RuntimeException e) {
            return; // no company context: never record under the wrong tenant
        }
        if (!queue.offer(new Queued(company, action))) {
            long n = dropped.incrementAndGet();
            if (n % 1000 == 1) {
                log.warn("agent action queue full; {} dropped since start", n);
            }
        }
    }

    @Override
    public long dropped() {
        return dropped.get();
    }

    private void drain() {
        while (running) {
            try {
                Queued first = queue.take();
                write(first);
                for (int i = 0; i < BATCH; i++) {
                    Queued next = queue.poll();
                    if (next == null) {
                        break;
                    }
                    write(next);
                }
            } catch (InterruptedException e) {
                if (!running) {
                    return;
                }
            } catch (RuntimeException e) {
                log.warn("agent action writer failed: {}", e.toString());
            }
        }
    }

    private void write(Queued q) {
        try {
            TenantContext.run(q.company(), () -> store.append(q.action()));
        } catch (RuntimeException e) {
            log.warn("agent action write failed ({} {}): {}", q.action().system(), q.action().tool(), e.toString());
        }
    }

    @PreDestroy
    void stop() {
        running = false;
        writer.interrupt();
    }
}
