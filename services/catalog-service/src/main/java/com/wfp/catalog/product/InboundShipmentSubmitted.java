package com.wfp.catalog.product;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** The parts of {@code inbound.InboundShipmentSubmitted.v1} catalog-service needs (events.md). */
record InboundShipmentSubmitted(UUID shipmentId, UUID sellerId, List<Line> lines) {

    static final String TOPIC = "inbound.inbound-shipment.events";
    static final String TYPE = "inbound.InboundShipmentSubmitted.v1";

    InboundShipmentSubmitted {
        Objects.requireNonNull(shipmentId, "shipmentId");
        Objects.requireNonNull(sellerId, "sellerId");
        lines = List.copyOf(lines); // also rejects null lines
        if (lines.isEmpty()) {
            throw new IllegalArgumentException("a submitted shipment has at least one line");
        }
    }

    record Line(UUID productId, TrackingMode trackingMode) {
        Line {
            Objects.requireNonNull(productId, "productId");
            Objects.requireNonNull(trackingMode, "trackingMode");
        }
    }
}
