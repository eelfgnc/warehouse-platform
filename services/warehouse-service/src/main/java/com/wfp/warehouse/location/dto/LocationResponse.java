package com.wfp.warehouse.location.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.warehouse.location.Location;
import com.wfp.warehouse.location.LocationType;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

public record LocationResponse(
        @Schema(requiredMode = REQUIRED) UUID id, @Schema(requiredMode = REQUIRED) UUID warehouseId,
        @Schema(requiredMode = REQUIRED) String code, @Schema(requiredMode = REQUIRED) LocationType type,
        @Schema(requiredMode = REQUIRED) boolean active, @Schema(requiredMode = REQUIRED) Instant createdAt,
        @Schema(requiredMode = REQUIRED) Instant updatedAt, @Schema(requiredMode = REQUIRED) long version) {

    public static LocationResponse from(Location l) {
        return new LocationResponse(l.getId(), l.getWarehouseId(), l.getCode(), l.getType(), l.isActive(),
                l.getCreatedAt(), l.getUpdatedAt(), l.getVersion());
    }
}
