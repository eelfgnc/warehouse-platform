package com.wfp.fulfillment.support;

import java.util.UUID;

/** Example CloudEvents for consumer tests (shape of architecture/services/events.md). */
public final class CloudEvents {

    private CloudEvents() {
    }

    public static String inboundShipmentSubmitted(UUID eventId) {
        return """
                {"specversion":"1.0","id":"%s","source":"/inbound-service",
                 "type":"inbound.InboundShipmentSubmitted.v1","subject":"0198c3a0-0000-7000-8000-0000000000c1",
                 "time":"2026-10-07T14:03:22.123Z","datacontenttype":"application/json",
                 "sellerid":"0198c3a0-0000-7000-8000-0000000000a1","unknownFutureAttribute":"ignored",
                 "data":{"lines":[{"productId":"0198c3a0-0000-7000-8000-0000000000d1","trackingMode":"QUANTITY"}]}}
                """.formatted(eventId);
    }

    /** An inbound-shipment event of any type with the given raw JSON {@code data}. */
    public static String inboundEvent(UUID eventId, String type, String dataJson) {
        return """
                {"specversion":"1.0","id":"%s","source":"/inbound-service","type":"%s",
                 "subject":"0198c3a0-0000-7000-8000-0000000000c1","time":"2026-10-07T14:03:22.123Z",
                 "datacontenttype":"application/json","sellerid":"0198c3a0-0000-7000-8000-0000000000a1",
                 "data":%s}
                """.formatted(eventId, type, dataJson);
    }
}
