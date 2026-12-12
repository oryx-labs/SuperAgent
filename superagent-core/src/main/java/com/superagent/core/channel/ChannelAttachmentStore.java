package com.superagent.core.channel;

import java.util.Optional;

/** Attachment references: one row per file a message carried, keyed by the channel's own identifier. */
public interface ChannelAttachmentStore {

    Optional<ChannelAttachment> find(String channel, String messageId, String externalKey);

    /** A file already saved with this content, for reusing it instead of storing a second copy. */
    Optional<ChannelAttachment> findByHash(String sha256);

    void save(ChannelAttachment attachment);
}
