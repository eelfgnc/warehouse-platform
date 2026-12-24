package com.wfp.warehouse.staff.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.warehouse.staff.StaffRole;
import com.wfp.warehouse.staff.StaffStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;

/** {@code GET /staff-members/me}: the source of the frontend's "my warehouses" (UC-WAREHOUSE-011 BR-2). */
public record OwnStaffProfileResponse(
        @Schema(requiredMode = REQUIRED) UUID id, @Schema(requiredMode = REQUIRED) String username,
        @Schema(requiredMode = REQUIRED) String firstName, @Schema(requiredMode = REQUIRED) String lastName,
        @Schema(requiredMode = REQUIRED) String email, @Schema(requiredMode = REQUIRED) StaffRole role,
        @Schema(requiredMode = REQUIRED) StaffStatus status,
        @Schema(requiredMode = REQUIRED) List<OwnWarehouseResponse> warehouses) {
}
