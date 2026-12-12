package com.superagent.core.channel;

/** Wrong bind-code guesses per external account, so a restart doesn't reset the lockout. */
public interface ChannelBindAttemptStore {

    int failures(String channel, String externalId);

    /** Records one wrong guess and returns the running count. */
    int increment(String channel, String externalId);

    void clear(String channel, String externalId);
}
