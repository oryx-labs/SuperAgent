package com.superagent.core.observability;

/**
 * The only thing modules below the observability module know. An implementation records asynchronously and never
 * lets a failure reach the caller; {@link #noop()} is for tests and for a deployment that turned it off.
 */
public interface SpanRecorder {

    TraceHandle startTrace(ObsTrace trace);

    SpanHandle startSpan(ObsSpan span);

    void modelCall(ObsModelCall call);

    void quality(QualitySignal signal);

    static SpanRecorder noop() {
        return Noop.INSTANCE;
    }

    /** Does nothing, cheaply. */
    final class Noop implements SpanRecorder {

        static final Noop INSTANCE = new Noop();

        private Noop() {
        }

        @Override
        public TraceHandle startTrace(ObsTrace trace) {
            return new TraceHandle() {
                @Override
                public String id() {
                    return trace.id();
                }

                @Override
                public void end(ObsStatus status, java.util.Map<String, Object> summary) {
                }
            };
        }

        @Override
        public SpanHandle startSpan(ObsSpan span) {
            return new SpanHandle() {
                @Override
                public String id() {
                    return span.id();
                }

                @Override
                public SpanHandle attribute(String key, Object value) {
                    return this;
                }

                @Override
                public SpanHandle model(String model, String provider, long in, long out, long cacheRead,
                                        long cacheWrite, Double costUsd) {
                    return this;
                }

                @Override
                public SpanHandle error(String code) {
                    return this;
                }

                @Override
                public void end(ObsStatus status) {
                }
            };
        }

        @Override
        public void modelCall(ObsModelCall call) {
        }

        @Override
        public void quality(QualitySignal signal) {
        }
    }
}
