package com.wfp.warehouse.staff.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;
import org.hibernate.validator.constraints.UniqueElements;

/** UC-WAREHOUSE-013: the whole new set, at least one warehouse (TL-16). */
public record ReplaceStaffWarehousesRequest(
        @NotEmpty @UniqueElements List<@NotNull UUID> warehouseIds,
        @NotNull Long version) {
}
