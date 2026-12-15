package com.superagent.notify;

import com.superagent.core.notify.ChannelInstance;
import com.superagent.core.notify.ChannelType;
import com.superagent.core.notify.Notification;

/**
 * One way of putting a notification on the wire. Implementations are Spring beans; the service picks the one whose
 * {@link #type()} matches the channel instance. They must fail with a message when the channel refuses the message,
 * so the delivery is retried and the failure is visible on the page.
 */
public interface NotifyChannel {

    ChannelType type();

    /**
     * @param config the instance's decrypted JSON configuration
     * @param target the delivery's target (a user id for in-app and SMS; empty for a robot or endpoint)
     */
    void send(ChannelInstance channel, Notification notification, String config, String target) throws Exception;

    /**
     * As above, with what the far side needs to confirm receipt. Channels that cannot receive a confirmation ignore it.
     */
    default void send(ChannelInstance channel, Notification notification, String config, String target,
                      DeliveryContext context) throws Exception {
        send(channel, notification, config, target);
    }
}
