package com.superagent.core.observability;

/** One open span: set what it did, then end it. */
public interface SpanHandle {

    String id();

    SpanHandle attribute(String key, Object value);

    SpanHandle model(String model, String provider, long in, long out, long cacheRead, long cacheWrite, Double costUsd);

    SpanHandle error(String code);

    void end(ObsStatus status);

    default void ok() {
        end(ObsStatus.OK);
    }
}
