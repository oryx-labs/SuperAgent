package com.superagent.core.chat;

import java.util.function.Consumer;

/**
 * Wakes a router when another router writes a live turn ({@code LISTEN live_turn} / {@code NOTIFY live_turn}, the
 * session id as payload): watchers poll anyway, this only makes them see new events at once.
 */
public interface LiveTurnNotifier {

    /** Calls {@code sessionChanged} with the session id on each notification; close the handle to stop listening. */
    AutoCloseable listen(Consumer<String> sessionChanged);
}
