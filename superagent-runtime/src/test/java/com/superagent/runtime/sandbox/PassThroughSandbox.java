package com.superagent.runtime.sandbox;

import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

import java.nio.file.Path;
import java.util.List;

/**
 * Unit tests start no real driver. This stands in for one: confined runs start (with no actual confinement), so the
 * CLI runners' tests can run their commands; tests that check the refusal install {@link RunSandbox#OFF} themselves.
 */
public final class PassThroughSandbox implements Sandbox, BeforeAllCallback {

    public PassThroughSandbox() {
    }

    @Override
    public String isolation() {
        return com.superagent.core.worker.IsolationLevel.BWRAP;
    }

    @Override
    public Runnable confine(ProcessBuilder pb, Path workdir, List<String> writable) {
        return () -> { };
    }

    @Override
    public void beforeAll(ExtensionContext context) {
        RunSandbox.install(this);
    }
}
