package com.wfp.warehouse.warehouse.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.warehouse.warehouse.Address;
import com.wfp.warehouse.warehouse.Warehouse;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/** The payload of the warehouse events without {@code occurredAt} (UC-WAREHOUSE-029). */
public record WarehouseBackfillItem(
        @Schema(requiredMode = REQUIRED) UUID warehouseId, @Schema(requiredMode = REQUIRED) String code,
        @Schema(requiredMode = REQUIRED) String name, @Schema(requiredMode = REQUIRED) Address address,
        @Schema(requiredMode = REQUIRED) String timeZone, @Schema(requiredMode = REQUIRED) boolean defaultForInbound,
        @Schema(requiredMode = REQUIRED) boolean active, @Schema(requiredMode = REQUIRED) long version) {

    public static WarehouseBackfillItem from(Warehouse w) {
        return new WarehouseBackfillItem(w.getId(), w.getCode(), w.getName(), w.getAddress(), w.getTimeZone(),
                w.isDefaultForInbound(), w.isActive(), w.getVersion());
    }
}
