package com.superagent.plugin.coding;

import com.superagent.runtime.sandbox.RunSandbox;
import com.superagent.runtime.sandbox.Sandbox;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

import java.nio.file.Path;
import java.util.List;

/** Unit tests start no real driver: a pass-through active sandbox stands in so confined git checks can run. */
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
