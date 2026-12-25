package com.superagent.platform.connector;

import com.superagent.core.permission.ResourceRef;
import com.superagent.permission.DefaultPolicy;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** M4: a connector's read tool is open to members by default; a write tool is closed until a rule allows it. */
class ConnectorToolPermissionsTest {

    @Test
    void readIsAllowedByDefaultAndWriteIsDenied() {
        ResourceRef read = new ResourceRef(ConnectorToolPermissions.TYPE, "github/get_file",
                Map.of("connector", "github", "tool", "get_file", "access", "read"));
        ResourceRef write = new ResourceRef(ConnectorToolPermissions.TYPE, "github/create_pr",
                Map.of("connector", "github", "tool", "create_pr", "access", "write"));
        assertThat(ConnectorToolPermissions.defaultPolicy(null, ConnectorToolPermissions.INVOKE, read, null, Map.of()))
                .isEqualTo(DefaultPolicy.Outcome.ALLOW);
        assertThat(ConnectorToolPermissions.defaultPolicy(null, ConnectorToolPermissions.INVOKE, write, null, Map.of()))
                .isEqualTo(DefaultPolicy.Outcome.DENY);
    }
}
