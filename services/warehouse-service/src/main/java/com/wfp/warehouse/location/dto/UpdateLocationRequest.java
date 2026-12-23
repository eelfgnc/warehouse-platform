package com.wfp.warehouse.location.dto;

import com.wfp.warehouse.location.LocationType;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/** UC-WAREHOUSE-008. The warehouse of a location never changes. */
public record UpdateLocationRequest(
        @NotNull @Pattern(regexp = CreateLocationRequest.CODE, message = CreateLocationRequest.CODE_MESSAGE) String code,
        @NotNull LocationType type,
        @NotNull Long version) {

    public UpdateLocationRequest {
        code = CreateLocationRequest.normalize(code);
    }
}
