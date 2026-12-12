package com.superagent.core.channel;

/** Why a message may be sent; a proactive send needs the owner's approval. */
public enum ChannelSendOrigin {
    /** A platform notice (urgent alert, digest, bind hint): fixed in form, sent on the platform's initiative. */
    SYSTEM,
    /** A reply into the conversation the message just came from. */
    PASSIVE_REPLY,
    /** A new conversation, a group message, a cross-person send. */
    PROACTIVE
}
