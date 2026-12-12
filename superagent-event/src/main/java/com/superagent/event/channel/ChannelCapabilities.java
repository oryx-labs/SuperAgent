package com.superagent.event.channel;

import com.superagent.core.inbox.EventSource;

/**
 * What one channel can do at the platform level. The sender degrades where a feature is missing (text instead of
 * a card, a name in the text instead of an @). {@code allGroupMessages} says whether the platform delivers group
 * messages that do not mention the bot at all: Feishu, DingTalk and WeCom only push mentions, so a routing rule
 * built on "every group message" needs this flag.
 */
public record ChannelCapabilities(
        String type,
        boolean direct,
        boolean group,
        boolean mentionBot,
        boolean allGroupMessages,
        boolean reply,
        boolean thread,
        boolean card,
        boolean media) {

    public static ChannelCapabilities of(String type) {
        return switch (type) {
            // Feishu delivers un-mentioned group messages when the app has the group-message permission; the
            // connector routes them to the chat's linked members, so it is declared as able to see them.
            case EventSource.FEISHU -> new ChannelCapabilities(type, true, true, true, true, true, true, true, true);
            case EventSource.DINGTALK -> new ChannelCapabilities(type, true, true, true, false, true, false, true, true);
            case EventSource.WECOM -> new ChannelCapabilities(type, true, true, true, false, true, false, true, true);
            case EventSource.WECHAT_MP -> new ChannelCapabilities(type, true, false, false, false, true, false, false, true);
            case EventSource.QQ_BOT -> new ChannelCapabilities(type, true, true, true, false, true, false, true, true);
            case EventSource.SLACK -> new ChannelCapabilities(type, true, true, true, true, true, true, true, true);
            case EventSource.WECHAT_PERSONAL, EventSource.QQ_PERSONAL ->
                    new ChannelCapabilities(type, true, true, false, false, true, false, false, true);
            default -> new ChannelCapabilities(type, true, false, false, false, false, false, false, false);
        };
    }
}
