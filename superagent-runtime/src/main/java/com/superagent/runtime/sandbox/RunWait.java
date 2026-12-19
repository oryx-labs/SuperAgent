package com.superagent.runtime.sandbox;

/**
 * The main process of a run's pod: stays up until the pod is deleted. The run itself starts later through
 * {@code kubectl exec}, its entry being {@link RunEntry}. JDK classes only, nothing printed to stdout.
 */
public final class RunWait {

    private RunWait() {
    }

    public static void main(String[] args) throws Exception {
        Thread.sleep(Long.MAX_VALUE);
    }
}
