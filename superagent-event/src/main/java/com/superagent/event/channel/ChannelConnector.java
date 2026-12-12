package com.superagent.event.channel;

/**
 * A messaging channel. The transport (long connection, webhook, polling) is the implementation's business; what
 * the core and the management page need from every provider is its type and what it can do.
 */
public interface ChannelConnector {

    /** The {@link com.superagent.core.inbox.EventSource} type, e.g. {@code feishu}. */
    String type();

    ChannelCapabilities capabilities();
}
