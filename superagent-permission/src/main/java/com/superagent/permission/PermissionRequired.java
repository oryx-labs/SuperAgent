package com.superagent.permission;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;

/**
 * Whether the permission engine must be present (M5): when it is (the default), a component that finds the engine or
 * the subject resolver missing denies. Only a single-machine install without the permission module says
 * {@code superagent.permission.required=false}, letting the callers' own relation checks decide, as they always did.
 */
public final class PermissionRequired {

    private static volatile Boolean override;

    private PermissionRequired() {
    }

    /** True unless explicitly configured off. */
    public static boolean required() {
        Boolean o = override;
        if (o != null) {
            return o;
        }
        return !"false".equalsIgnoreCase(System.getProperty("superagent.permission.required", "true"));
    }

    /** Spring wires the configured value here; tests may set it too. */
    public static void set(boolean value) {
        override = value;
    }

    @Configuration(proxyBeanMethods = false)
    public static class Wiring {
        Wiring(@Value("${superagent.permission.required:true}") boolean required) {
            PermissionRequired.set(required);
        }
    }
}
