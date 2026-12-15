package com.superagent.api.channel;

import java.util.List;

/**
 * An administrator sending one message to an employee's channel: {@code attachments} are Files ids, sent after the
 * text (an image as an image, anything else as a file). {@code format}: text, markdown or card. {@code destination}
 * answers a specific message / thread (Feishu message id, Slack ts, QQ msg id); null sends a new message.
 */
public record SaveOutboundRequest(String owner, String channel, String text, List<String> attachments,
                                  String format, String senderIdentity, String destination) {

    public SaveOutboundRequest(String owner, String channel, String text, List<String> attachments, String format,
                               String senderIdentity) {
        this(owner, channel, text, attachments, format, senderIdentity, null);
    }
}
