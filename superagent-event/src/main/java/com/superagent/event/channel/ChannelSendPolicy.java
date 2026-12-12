package com.superagent.event.channel;

import com.superagent.core.channel.ChannelSendOrigin;
import com.superagent.core.error.ForbiddenException;

/** Who may put a message on a channel: system notices and replies are allowed; a proactive send needs approval. */
public final class ChannelSendPolicy {

    private ChannelSendPolicy() {
    }

    public static void requireAllowed(ChannelSendOrigin origin, boolean approved) {
        if (origin == ChannelSendOrigin.PROACTIVE && !approved) {
            throw new ForbiddenException("主动对外发送需要本人确认");
        }
    }
}
