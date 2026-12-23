package com.wfp.warehouse.warehouse.dto;

import com.wfp.warehouse.common.validation.NoNul;
import com.wfp.warehouse.warehouse.Address;
import com.wfp.warehouse.warehouse.IanaTimeZone;
import com.wfp.warehouse.warehouse.Text;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** UC-WAREHOUSE-003. The code cannot be changed; {@code dayStartTime} is required (decision of issue #56). */
public record UpdateWarehouseRequest(
        @NotBlank @Size(max = 200) @NoNul String name,
        @NotNull @Valid Address address,
        @NotBlank @IanaTimeZone String timeZone,
        @Schema(description = "Warehouse-local time HH:mm", example = "06:00")
        @NotNull @Pattern(regexp = CreateWarehouseRequest.DAY_START, message = CreateWarehouseRequest.DAY_START_MESSAGE)
        String dayStartTime,
        @NotNull Long version) {

    public UpdateWarehouseRequest {
        name = Text.strip(name);
    }
}
