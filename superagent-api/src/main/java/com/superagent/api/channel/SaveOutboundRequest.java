package com.superagent.api.channel;

import java.util.List;

/**
 * An administrator sending one message to an employee's channel: {@code attachments} are Files ids, sent after the
 * text (an image as an image, anything else as a file). {@code format}: text, markdown or card.
 */
public record SaveOutboundRequest(String owner, String channel, String text, List<String> attachments,
                                  String format, String senderIdentity) {
}
