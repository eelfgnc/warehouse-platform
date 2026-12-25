package com.wfp.inventory.adjustment.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.inventory.unit.UnitStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/** A serialized unit of an adjustment (staff view). */
@Schema(name = "AdjustmentUnit")
public record AdjustmentUnit(
        @Schema(requiredMode = REQUIRED) UUID unitId, @Schema(requiredMode = REQUIRED) String barcode,
        @Schema(requiredMode = REQUIRED) UnitStatus fromStatus, @Schema(requiredMode = REQUIRED) UnitStatus toStatus) {
}
