package com.superagent.event.channel;

import java.util.Map;

/** A channel whose inbound events arrive on a public callback URL. */
public interface ChannelWebhook {

    String type();

    /** URL verification: the body to echo back, or null when the request carries no valid proof. */
    String verify(String companyId, Map<String, String> query);

    /** An event: the body to answer with at once; parsing and storage happen after the ack. */
    String receive(String companyId, Map<String, String> query, String body);

    /**
     * The same event with its HTTP headers, for a channel that signs a header (Slack). A channel that only reads
     * the query and body keeps the three-argument form above.
     */
    default String receive(String companyId, Map<String, String> query, Map<String, String> headers, String body) {
        return receive(companyId, query, body);
    }
}
