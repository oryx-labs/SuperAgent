package com.superagent.notify;

import java.util.List;

/**
 * What a channel needs to let the far side confirm receipt: the company and the deliveries it is carrying. A webhook
 * puts an ack URL in its payload; the receiver POSTs to it and the notification stops repeating.
 */
public record DeliveryContext(String companyId, List<String> deliveryIds) {

    public DeliveryContext {
        deliveryIds = deliveryIds == null ? List.of() : List.copyOf(deliveryIds);
    }

    /** The path a receiver calls to confirm; it needs no session, the random delivery id is the proof. */
    public String ackPath(String deliveryId) {
        return "/api/v1/notifications/ack/" + companyId + "/" + deliveryId;
    }
}
