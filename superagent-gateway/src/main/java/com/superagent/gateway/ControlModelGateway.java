package com.superagent.gateway;

import com.superagent.core.error.ForbiddenException;
import com.superagent.core.gateway.WorkerGateway;
import com.superagent.worker.gateway.Keys;
import com.superagent.worker.gateway.ModelGateway;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.Optional;

/**
 * The control plane's own loopback model gateway: the system's small calls ({@code ModelApi}: judging difficulty,
 * summaries, tags) go through the same reverse proxy as a run in a Worker, with a run token bound to this control
 * plane ({@link #WORKER} instead of a Worker id). The company's key stays here, and small calls are rate-limited and
 * metered like a run. Started on first use.
 */
@Component
public class ControlModelGateway {

    /** The Worker name control-plane run tokens are bound to (no real Worker has it). */
    public static final String WORKER = "control-plane";

    private static final Logger log = LoggerFactory.getLogger(ControlModelGateway.class);

    private final WorkerGateway keys;
    private ModelGateway gateway;

    public ControlModelGateway(WorkerGateway keys) {
        this.keys = keys;
    }

    /** The gateway's address ({@code http://127.0.0.1:<port>}), starting it if needed; null if it can't start. */
    public synchronized String address() {
        if (gateway == null) {
            try {
                gateway = ModelGateway.start(new LocalKeys(keys));
            } catch (IOException e) {
                log.warn("control-plane model gateway did not start: {}", e.toString());
                return null;
            }
        }
        return gateway.address();
    }

    @PreDestroy
    void stop() {
        if (gateway != null) {
            gateway.close();
        }
    }

    /** A Worker's side of the connection, with the fixed name control-plane small-call tokens are bound to. */
    private static final class LocalKeys implements Keys {
        private final WorkerGateway gateway;

        LocalKeys(WorkerGateway gateway) {
            this.gateway = gateway;
        }

        @Override
        public Optional<Key> key(String token, String callId, Key failed, String reason) throws IOException {
            try {
                return gateway.key(WORKER, token, callId, failed == null ? null : failed.id(), reason)
                        .map(k -> new Key(k.id(), k.cli(), k.protocol(), k.model(), k.baseUrl(), k.apiKey(),
                                k.bearer(), k.allowedModels()));
            } catch (WorkerGateway.BadToken e) {
                throw new Refused(401, e.getMessage());
            } catch (WorkerGateway.RateLimited e) {
                throw new Refused(429, e.getMessage(), e.retryAfterSeconds());
            } catch (ForbiddenException e) {
                throw new Refused(403, e.getMessage());
            }
        }

        @Override
        public void callEnded(String token, String callId) {
            gateway.callEnded(WORKER, token, callId);
        }

        @Override
        public void used(String token, String model, long input, long output, long cacheRead, long cacheWrite) {
            gateway.used(WORKER, token, model, input, output, cacheRead, cacheWrite);
        }
    }
}
