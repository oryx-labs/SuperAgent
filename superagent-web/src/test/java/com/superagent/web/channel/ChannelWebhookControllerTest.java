package com.superagent.web.channel;

import com.superagent.core.error.ForbiddenException;
import com.superagent.core.error.NotFoundException;
import com.superagent.event.channel.ChannelWebhook;
import com.superagent.event.channel.ChannelWebhookRegistry;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The shared callback path hands verification and events to the channel's own implementation. */
class ChannelWebhookControllerTest {

    private static class FakeWebhook implements ChannelWebhook {
        String verified;
        String received;

        @Override
        public String type() {
            return "fake";
        }

        @Override
        public String verify(String companyId, Map<String, String> query) {
            verified = companyId + ":" + query.get("echostr");
            return "echo";
        }

        @Override
        public String receive(String companyId, Map<String, String> query, String body) {
            received = companyId + ":" + body;
            return "";
        }
    }

    private final FakeWebhook fake = new FakeWebhook();
    private final ChannelWebhookController controller =
            new ChannelWebhookController(new ChannelWebhookRegistry(List.of(fake)));

    @Test
    void verificationGoesToTheChannelsOwnCheck() {
        assertThat(controller.verify("fake", "acme", Map.of("echostr", "nonce"))).isEqualTo("echo");
        assertThat(fake.verified).isEqualTo("acme:nonce");
    }

    @Test
    void anEventIsAcknowledgedByTheChannel() {
        assertThat(controller.receive("fake", "acme", Map.of(), Map.of(), "<xml/>")).isEmpty();
        assertThat(fake.received).isEqualTo("acme:<xml/>");
    }

    @Test
    void anUnknownChannelIsNotFoundAndAFailedCheckIsForbidden() {
        assertThatThrownBy(() -> controller.receive("nope", "acme", Map.of(), Map.of(), ""))
                .isInstanceOf(NotFoundException.class);

        FakeWebhook rejecting = new FakeWebhook() {
            @Override
            public String verify(String companyId, Map<String, String> query) {
                return null;
            }
        };
        ChannelWebhookController c = new ChannelWebhookController(new ChannelWebhookRegistry(List.of(rejecting)));
        assertThatThrownBy(() -> c.verify("fake", "acme", Map.of())).isInstanceOf(ForbiddenException.class);
    }
}
