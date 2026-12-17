package com.wfp.catalog.product;

import java.util.List;
import java.util.UUID;

/**
 * Validated list filters. {@code sellerId} is already resolved by the caller's tenancy: the token's seller for
 * sellers, the optional query filter for staff.
 */
public record ProductFilter(UUID sellerId, String q, String sku, Boolean active, List<TrackingMode> trackingModes) {
}
