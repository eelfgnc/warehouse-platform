package com.wfp.warehouse.task.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/** The facts a source can have, by kind of source. Nothing else of the stored context is shown. */
public record TaskSourceAttributes(
        @Schema(format = "date") String expectedArrivalDate,
        Integer packageCount,
        Boolean hasDiscrepancy,
        String orderType,
        UUID quarantineLotId,
        String decision,
        String locationCode,
        String sourceShipmentNumber,
        String trackingMode) {
}
