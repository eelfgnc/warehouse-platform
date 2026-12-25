package com.wfp.inventory.quarantine.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.inventory.quarantine.RejectionReason;
import com.wfp.inventory.unit.UnitStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

@Schema(name = "QuarantineLotUnit")
public record LotUnit(
        @Schema(requiredMode = REQUIRED) UUID unitId, @Schema(requiredMode = REQUIRED) String barcode,
        String manufacturerSerial, RejectionReason reasonCode, @Schema(requiredMode = REQUIRED) UnitStatus status) {
}
