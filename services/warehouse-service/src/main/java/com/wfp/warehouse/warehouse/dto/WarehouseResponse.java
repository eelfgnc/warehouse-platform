package com.wfp.warehouse.warehouse.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.warehouse.warehouse.Address;
import com.wfp.warehouse.warehouse.Warehouse;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

public record WarehouseResponse(
        @Schema(requiredMode = REQUIRED) UUID id, @Schema(requiredMode = REQUIRED) String code,
        @Schema(requiredMode = REQUIRED) String name, @Schema(requiredMode = REQUIRED) Address address,
        @Schema(requiredMode = REQUIRED) String timeZone,
        @Schema(requiredMode = REQUIRED, example = "06:00") String dayStartTime,
        @Schema(requiredMode = REQUIRED) boolean defaultForInbound, @Schema(requiredMode = REQUIRED) boolean active,
        @Schema(requiredMode = REQUIRED) Instant createdAt, @Schema(requiredMode = REQUIRED) Instant updatedAt,
        @Schema(requiredMode = REQUIRED) long version) {

    public static WarehouseResponse from(Warehouse w) {
        // minute precision, so LocalTime prints HH:mm
        return new WarehouseResponse(w.getId(), w.getCode(), w.getName(), w.getAddress(), w.getTimeZone(),
                w.getDayStartTime().toString(), w.isDefaultForInbound(), w.isActive(), w.getCreatedAt(),
                w.getUpdatedAt(), w.getVersion());
    }
}
