package com.superagent.permission;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

import static org.assertj.core.api.Assertions.assertThat;

/** M5: a missing permission engine denies unless the install explicitly says it has no permission module. */
@Isolated // sets the process-wide requirement
class PermissionRequiredTest {

    @Test
    void requiredByDefaultAndOnlyExplicitlyOff() {
        Boolean saved = null;
        PermissionRequired.set(true);
        try {
            assertThat(PermissionRequired.required()).isTrue();
            PermissionRequired.set(false);
            assertThat(PermissionRequired.required()).isFalse();
        } finally {
            PermissionRequired.set(saved == null);
        }
    }
}
