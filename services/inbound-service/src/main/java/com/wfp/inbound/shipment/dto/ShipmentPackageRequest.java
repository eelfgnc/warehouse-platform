package com.wfp.inbound.shipment.dto;

import com.wfp.inbound.common.validation.NoNul;
import jakarta.validation.constraints.Size;

public record ShipmentPackageRequest(@Size(max = 100) @NoNul String carrier,
                                     @Size(max = 100) @NoNul String trackingNumber) {

    public ShipmentPackageRequest {
        carrier = stripToNull(carrier);
        trackingNumber = stripToNull(trackingNumber);
    }

    private static String stripToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
