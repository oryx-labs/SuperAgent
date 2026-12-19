package com.superagent.worker.gateway;

import com.superagent.worker.protocol.Message;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The Worker's asks over the connection: the call id goes with them, busy becomes a 429 with Retry-After, end sent. */
class AskedKeysTest {

    @Test
    void busyIsRefused429WithRetryAfterAndTheCallEndIsSent() throws Exception {
        List<Message> sent = new CopyOnWriteArrayList<>();
        AskedKeys keys = new AskedKeys(sent::add);
        ExecutorService exec = Executors.newSingleThreadExecutor();
        try {
            Future<?> ask = exec.submit(() -> assertThatThrownBy(() -> keys.key("tok", "call-1", null, null))
                    .isInstanceOfSatisfying(Keys.Refused.class, e -> {
                        assertThat(e.status()).isEqualTo(429);
                        assertThat(e.retryAfterSeconds()).isEqualTo(23);
                        assertThat(e.getMessage()).contains("上限");
                    }));
            Message.GatewayKeyAsk a = awaitAsk(sent);
            assertThat(a.callId()).isEqualTo("call-1");
            keys.answered(new Message.GatewayKey(a.id(), new Message.ErrorBody(Message.ErrorCode.busy, "已达上限", true),
                    null, null, null, null, null, null, null, 23));
            ask.get(5, TimeUnit.SECONDS);

            keys.callEnded("tok", "call-1");
            assertThat(sent).last().isEqualTo(new Message.GatewayCallEnd("tok", "call-1"));
        } finally {
            exec.shutdownNow();
        }
    }

    /**
     * Connected to two routers: a run token is known only to the router that started the run. The ask tries the other
     * router after a "not mine", then goes straight to the one that knew it; what the call used goes there too.
     */
    @Test
    void aClusterTokenIsAskedOfTheRouterThatStartedTheRun() throws Exception {
        List<Message> toA = new CopyOnWriteArrayList<>();
        List<Message> toB = new CopyOnWriteArrayList<>();
        AskedKeys[] holder = new AskedKeys[1];
        // Router A doesn't know the token; router B gave the run its token and answers with a key.
        AskedKeys.Router a = m -> {
            toA.add(m);
            if (m instanceof Message.GatewayKeyAsk ask) {
                holder[0].answered(new Message.GatewayKey(ask.id(), new Message.ErrorBody(Message.ErrorCode.revoked,
                        "no such run token", false), null, null, null, null, null, null, null));
            }
        };
        AskedKeys.Router b = m -> {
            toB.add(m);
            if (m instanceof Message.GatewayKeyAsk ask) {
                holder[0].answered(new Message.GatewayKey(ask.id(), null, "k1", "claude", "anthropic", "m",
                        "https://api.example", "sk-x", true));
            }
        };
        AskedKeys keys = new AskedKeys(() -> List.of(a, b));
        holder[0] = keys;

        assertThat(keys.key("tok", "call-1", null, null)).get().satisfies(k -> assertThat(k.id()).isEqualTo("k1"));
        assertThat(toA).hasSize(1);
        assertThat(toB).hasSize(1);

        // B is remembered for this token: the next ask and the usage report go straight to it.
        keys.key("tok", "call-2", null, null);
        keys.used("tok", "m", 10, 2, 0, 0);
        assertThat(toA).as("not asked again").hasSize(1);
        assertThat(toB).hasSize(3);
        assertThat(toB).last().isInstanceOf(Message.GatewayUsed.class);

        // A token no router knows is still refused (401) after both were asked.
        AskedKeys onlyA = new AskedKeys(() -> List.of(a));
        holder[0] = onlyA;
        assertThatThrownBy(() -> onlyA.key("gone", "call-3", null, null))
                .isInstanceOfSatisfying(Keys.Refused.class, e -> assertThat(e.status()).isEqualTo(401));
    }

    private static Message.GatewayKeyAsk awaitAsk(List<Message> sent) throws InterruptedException {
        for (int i = 0; i < 200; i++) {
            for (Message m : sent) {
                if (m instanceof Message.GatewayKeyAsk a) {
                    return a;
                }
            }
            Thread.sleep(10);
        }
        throw new AssertionError("no ask was sent");
    }
}
