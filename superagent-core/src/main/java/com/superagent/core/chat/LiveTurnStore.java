package com.superagent.core.chat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * The live turns of every router, in the company's database. The router running a turn writes it here as it goes;
 * any router reads it to answer {@code /live}, {@code /live/stream} and {@code /replying}, and to find the router a
 * stop has to be passed on to. A running row whose owner stopped updating it (that router died) is treated as gone
 * after {@link #STALE}.
 */
public interface LiveTurnStore {

    /** How long a running turn may go without being updated before its router is taken to be gone. */
    Duration STALE = Duration.ofSeconds(30);

    /** A turn starts in {@code sessionId}: its row replaces any earlier one, and its events start over at 1. */
    void start(LiveTurnRow row);

    /** Appends events (numbered after the last), and updates the text, activity and time of the running turn. */
    void append(String sessionId, List<LiveEventRow> events, String text, String activity, Instant now);

    /** The turn ended: the row stays (not running) so a late viewer can still read its events. */
    void finish(String sessionId, String state, Instant now);

    /** The row, whatever its state; empty when there is none. */
    Optional<LiveTurnRow> find(String sessionId);

    /** The turn running in {@code sessionId} right now (fresh within {@link #STALE}). */
    Optional<LiveTurnRow> runningBySession(String sessionId, Instant now);

    /** The turn running for {@code agentId} right now (fresh within {@link #STALE}), whichever session it's in. */
    Optional<LiveTurnRow> runningByAgent(String agentId, Instant now);

    /** Every turn running right now (fresh within {@link #STALE}), for {@code /agents/replying}. */
    List<LiveTurnRow> running(Instant now);

    /** Events of the turn after {@code afterSeq}, oldest first. */
    List<LiveEventRow> eventsAfter(String sessionId, long afterSeq);

    /** Drops turns last updated before {@code before} (and their events): called periodically, by one router. */
    void cleanup(Instant before);
}
