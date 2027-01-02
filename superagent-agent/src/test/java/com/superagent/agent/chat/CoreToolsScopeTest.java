package com.superagent.agent.chat;

import com.superagent.core.security.RunContext;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The grant offers every core tool by plain prefix; the run's scope, built from the same list, must agree. */
class CoreToolsScopeTest {

    @Test
    void theScopeOfAChatTurnLetsEveryCoreToolThrough() {
        RunContext ctx = new RunContext("c1", "ada", RunContext.CREDENTIAL_COMPANY, null, null, null, null,
                ChatService.CORE_TOOLS);
        for (String t : ChatService.CORE_TOOLS) {
            String tool = t.endsWith("_") ? t + "list" : t;
            assertThat(ctx.allows(tool)).as(tool).isTrue();
        }
    }
}
