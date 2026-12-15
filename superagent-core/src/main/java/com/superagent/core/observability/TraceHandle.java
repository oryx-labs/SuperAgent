package com.superagent.core.observability;

import java.util.Map;

/** One open trace; ending it closes the run. */
public interface TraceHandle {

    String id();

    void end(ObsStatus status, Map<String, Object> summary);
}
