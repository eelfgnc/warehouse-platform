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
import java.util.Locale;

/** UC-WAREHOUSE-001. {@code code} is converted to upper case before validation. */
public record CreateWarehouseRequest(
        @NotNull @Pattern(regexp = "[A-Z0-9][A-Z0-9_-]{0,31}",
                message = "must have 1 to 32 letters, digits, _ or - and start with a letter or digit") String code,
        @NotBlank @Size(max = 200) @NoNul String name,
        @NotNull @Valid Address address,
        @NotBlank @IanaTimeZone String timeZone,
        @Schema(description = "Warehouse-local time HH:mm; default 06:00", example = "06:00")
        @Pattern(regexp = DAY_START, message = DAY_START_MESSAGE) String dayStartTime) {

    static final String DAY_START = "([01][0-9]|2[0-3]):[0-5][0-9]";
    static final String DAY_START_MESSAGE = "must be a time HH:mm between 00:00 and 23:59";

    public CreateWarehouseRequest {
        code = code == null ? null : code.strip().toUpperCase(Locale.ROOT);
        name = Text.strip(name);
    }
}
