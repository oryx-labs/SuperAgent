package com.superagent.worker.gateway;

import com.superagent.worker.protocol.Message;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * {@link Keys} asked of the control plane over the Worker's connection ({@code gateway.key.ask}, protocol 1.16). In a
 * cluster the Worker is connected to every router and a run token is known only to the router that started the run:
 * the ask goes to the router that answered for that token before, else to each in turn until one knows it.
 */
public final class AskedKeys implements Keys {

    static final Duration ANSWER = Duration.ofSeconds(15);
    /** Tokens remembered with their router; past this the memory is simply cleared (a later ask finds it again). */
    static final int REMEMBERED = 10_000;

    /** One router connection: puts a message on it now, or throws (it's down). */
    public interface Router {
        void send(Message m);
    }

    private final Supplier<List<Router>> routers;
    private final Map<String, CompletableFuture<Message.GatewayKey>> waiting = new ConcurrentHashMap<>();
    private final Map<String, Router> owner = new ConcurrentHashMap<>();

    /** One connection only: {@code send} puts a message on it now, or throws (none up). */
    public AskedKeys(Consumer<Message> send) {
        Router only = send::accept;
        this.routers = () -> List.of(only);
    }

    /** Several router connections, the ones up now. */
    public AskedKeys(Supplier<List<Router>> routers) {
        this.routers = routers;
    }

    @Override
    public Optional<Key> key(String token, String callId, Key failed, String reason) throws IOException {
        List<Router> order = order(token);
        if (order.isEmpty()) {
            throw new IOException("the control plane can't be asked for the key now: not connected");
        }
        for (int i = 0; i < order.size(); i++) {
            Router router = order.get(i);
            try {
                Optional<Key> key = ask(router, token, callId, failed, reason);
                remember(token, router);
                return key;
            } catch (Refused r) {
                if (r.status() != 401 || i == order.size() - 1) {
                    throw r;
                }
                // Not this router's token: the next one may have started the run.
            } catch (IOException e) {
                if (i == order.size() - 1) {
                    throw e;
                }
            }
        }
        throw new IOException("no router knows this run token");
    }

    private Optional<Key> ask(Router router, String token, String callId, Key failed, String reason) throws IOException {
        String id = "g-" + UUID.randomUUID();
        CompletableFuture<Message.GatewayKey> answer = new CompletableFuture<>();
        waiting.put(id, answer);
        try {
            router.send(new Message.GatewayKeyAsk(id, token, failed == null ? null : failed.id(), reason, callId));
            Message.GatewayKey k = answer.get(ANSWER.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS);
            if (k.error() != null) {
                return switch (k.error().code()) {
                    case not_found -> Optional.empty();
                    case revoked -> throw new Refused(401, k.error().message());
                    case busy -> throw new Refused(429, k.error().message(),
                            k.retryAfter() == null ? 0 : k.retryAfter());
                    default -> throw new Refused(403, k.error().message());
                };
            }
            return Optional.of(new Key(k.key(), k.cli(), k.protocol(), k.model(), k.baseUrl(), k.apiKey(),
                    Boolean.TRUE.equals(k.bearer()), k.allowedModels()));
        } catch (RuntimeException e) {
            if (e instanceof Refused r) {
                throw r;
            }
            throw new IOException("the control plane can't be asked for the key now: " + e.getMessage(), e);
        } catch (TimeoutException e) {
            throw new IOException("the control plane didn't give the key within " + ANSWER.toSeconds() + "s", e);
        } catch (ExecutionException e) {
            throw new IOException("asking for the key failed: " + e.getCause(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted asking for the key", e);
        } finally {
            waiting.remove(id);
        }
    }

    /** The router that answered for {@code token} first (while it's still up), then the others. */
    private List<Router> order(String token) {
        List<Router> up = new ArrayList<>(routers.get());
        Router known = token == null ? null : owner.get(token);
        if (known != null && up.remove(known)) {
            up.add(0, known);
        }
        return up;
    }

    private void remember(String token, Router router) {
        if (token == null) {
            return;
        }
        if (owner.size() >= REMEMBERED) {
            owner.clear();
        }
        owner.put(token, router);
    }

    /** The control plane's answer to one of the asks. */
    public void answered(Message.GatewayKey k) {
        CompletableFuture<Message.GatewayKey> f = waiting.get(k.id());
        if (f != null) {
            f.complete(k);
        }
    }

    @Override
    public void callEnded(String token, String callId) {
        tell(token, new Message.GatewayCallEnd(token, callId));
    }

    @Override
    public void used(String token, String model, long input, long output, long cacheRead, long cacheWrite) {
        tell(token, new Message.GatewayUsed(token, model, input, output, cacheRead, cacheWrite));
    }

    /** To the router that owns the token; nothing to tell when none is up. */
    private void tell(String token, Message m) {
        List<Router> order = order(token);
        if (!order.isEmpty()) {
            order.get(0).send(m);
        }
    }
}
