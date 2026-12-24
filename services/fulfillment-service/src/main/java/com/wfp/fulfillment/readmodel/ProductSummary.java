package com.wfp.fulfillment.readmodel;

import java.util.UUID;

/** What an order line is validated against and takes its snapshot from (UC-FULFILLMENT-001, 007, 008). */
public record ProductSummary(UUID productId, String sku, String name, TrackingMode trackingMode, boolean active) {
}
