package com.wfp.warehouse.location.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.warehouse.location.Location;
import com.wfp.warehouse.location.LocationType;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/** The payload of the location events without {@code occurredAt} (UC-WAREHOUSE-029). */
public record LocationBackfillItem(
        @Schema(requiredMode = REQUIRED) UUID locationId, @Schema(requiredMode = REQUIRED) UUID warehouseId,
        @Schema(requiredMode = REQUIRED) String code, @Schema(requiredMode = REQUIRED) LocationType type,
        @Schema(requiredMode = REQUIRED) boolean active, @Schema(requiredMode = REQUIRED) long version) {

    public static LocationBackfillItem from(Location l) {
        return new LocationBackfillItem(l.getId(), l.getWarehouseId(), l.getCode(), l.getType(), l.isActive(),
                l.getVersion());
    }
}
