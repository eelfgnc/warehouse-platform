package com.wfp.inventory.move.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/** A serialized unit of a move. */
@Schema(name = "MoveUnit")
public record MoveUnit(
        @Schema(requiredMode = REQUIRED) UUID unitId, @Schema(requiredMode = REQUIRED) String barcode) {
}
