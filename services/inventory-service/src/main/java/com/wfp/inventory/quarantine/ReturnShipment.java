package com.wfp.inventory.quarantine;

import java.time.Instant;
import java.util.UUID;

/** The shipment of a return-to-seller order, which closes its lot. */
record ReturnShipment(UUID orderId, String carrier, String trackingNumber, Instant shippedAt) {
}
