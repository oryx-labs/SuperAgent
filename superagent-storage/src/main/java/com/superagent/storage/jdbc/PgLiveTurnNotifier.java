package com.superagent.storage.jdbc;

import com.superagent.core.chat.LiveTurnNotifier;
import org.postgresql.PGConnection;
import org.postgresql.PGNotification;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * {@code LISTEN live_turn} on a connection of its own (not the shared pool's): each {@code NOTIFY} wakes the
 * listeners with its session-id payload. Reconnects on its own when the connection drops; while it is down, watchers
 * on this router fall back to polling.
 */
public class PgLiveTurnNotifier implements LiveTurnNotifier, AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(PgLiveTurnNotifier.class);

    private final String url;
    private final String username;
    private final String password;
    private final List<Consumer<String>> listeners = new CopyOnWriteArrayList<>();
    private final Thread thread;
    private volatile boolean running = true;

    public PgLiveTurnNotifier(String url, String username, String password) {
        this.url = url;
        this.username = username;
        this.password = password;
        this.thread = new Thread(this::loop, "live-turn-listen");
        this.thread.setDaemon(true);
        this.thread.start();
    }

    @Override
    public AutoCloseable listen(Consumer<String> sessionChanged) {
        listeners.add(sessionChanged);
        return () -> listeners.remove(sessionChanged);
    }

    private void loop() {
        while (running) {
            try (Connection connection = DriverManager.getConnection(url, username, password)) {
                try (Statement statement = connection.createStatement()) {
                    statement.execute("LISTEN live_turn");
                }
                PGConnection pg = connection.unwrap(PGConnection.class);
                while (running) {
                    PGNotification[] notifications = pg.getNotifications(1000);
                    if (notifications != null) {
                        for (PGNotification n : notifications) {
                            String sessionId = n.getParameter();
                            if (sessionId != null) {
                                listeners.forEach(l -> l.accept(sessionId));
                            }
                        }
                    }
                }
            } catch (Exception e) {
                if (running) {
                    log.warn("live turn listener lost its connection, retrying: {}", e.getMessage());
                    try {
                        Thread.sleep(1000);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
            }
        }
    }

    @Override
    public void close() {
        running = false;
        thread.interrupt();
    }
}
