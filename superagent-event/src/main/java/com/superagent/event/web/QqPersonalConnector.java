package com.superagent.event.web;

import com.superagent.core.inbox.EventSource;
import com.superagent.core.inbox.EventSourceStore;
import com.superagent.event.InboxService;
import com.superagent.event.channel.ChannelIdentityService;
import com.superagent.platform.integration.IntegrationService;
import org.springframework.stereotype.Component;

/** Personal QQ through a third-party gateway; off unless the company configures it. */
@Component
public class QqPersonalConnector extends GatewayConnector {

    public QqPersonalConnector(IntegrationService integrations, ChannelIdentityService identities,
                               EventSourceStore links, InboxService inbox) {
        super(EventSource.QQ_PERSONAL, IntegrationService.QQ_PERSONAL, integrations, identities, links, inbox);
    }
}
