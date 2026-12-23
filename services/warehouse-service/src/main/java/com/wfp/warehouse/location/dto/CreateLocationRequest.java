package com.wfp.warehouse.location.dto;

import com.wfp.warehouse.location.LocationType;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.Locale;
import java.util.UUID;

/** UC-WAREHOUSE-006. {@code code} is converted to upper case before validation. */
public record CreateLocationRequest(
        @NotNull UUID warehouseId,
        @NotNull @Pattern(regexp = CODE, message = CODE_MESSAGE) String code,
        @NotNull LocationType type) {

    static final String CODE = "[A-Z0-9][A-Z0-9_.-]{0,63}";
    static final String CODE_MESSAGE =
            "must have 1 to 64 letters, digits, _ . or - and start with a letter or digit";

    public CreateLocationRequest {
        code = normalize(code);
    }

    static String normalize(String code) {
        return code == null ? null : code.strip().toUpperCase(Locale.ROOT);
    }
}
