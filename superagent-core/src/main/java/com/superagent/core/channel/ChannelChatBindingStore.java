package com.superagent.core.channel;

import java.util.List;
import java.util.Optional;

/** Which project a chat feeds; one binding per chat. */
public interface ChannelChatBindingStore {

    Optional<ChannelChatBinding> find(String channel, String externalChatId);

    void save(ChannelChatBinding binding);

    void delete(String channel, String externalChatId);

    List<ChannelChatBinding> byProject(String projectId);

    /** Every binding of the company, newest first. */
    List<ChannelChatBinding> list();
}
