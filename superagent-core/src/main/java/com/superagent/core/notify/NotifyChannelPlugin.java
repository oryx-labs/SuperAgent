package com.superagent.core.notify;

/**
 * A delivery channel written in code, for a protocol the built-in adapters do not speak. Implement it, register the
 * bean, and a channel of type {@code plugin} with {@code {"plugin": "<name>"}} in its configuration sends through it.
 * It receives the same notification and configuration as a built-in channel; throwing reports the failure and the
 * delivery is retried like any other.
 */
public interface NotifyChannelPlugin {

    /** The name a channel instance names in its configuration ({@code {"plugin": "<name>"}}); unique per company. */
    String name();

    /** @param config the instance's decrypted JSON configuration; {@code target} the delivery's target, if any */
    void send(ChannelInstance channel, Notification notification, String config, String target) throws Exception;
}
