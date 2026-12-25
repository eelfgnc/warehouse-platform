package com.wfp.warehouse.staff.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.warehouse.staff.KeycloakSyncStatus;
import com.wfp.warehouse.staff.StaffRole;
import com.wfp.warehouse.staff.StaffStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;

/** A list item of UC-WAREHOUSE-011. For a manager, {@code warehouseIds} has only the manager's own warehouses. */
public record StaffMemberSummaryResponse(
        @Schema(requiredMode = REQUIRED) UUID id, @Schema(requiredMode = REQUIRED) String username,
        @Schema(requiredMode = REQUIRED) String firstName, @Schema(requiredMode = REQUIRED) String lastName,
        @Schema(requiredMode = REQUIRED) String email, @Schema(requiredMode = REQUIRED) StaffRole role,
        @Schema(requiredMode = REQUIRED) StaffStatus status, @Schema(requiredMode = REQUIRED) List<UUID> warehouseIds,
        @Schema(requiredMode = REQUIRED) KeycloakSyncStatus keycloakSyncStatus,
        @Schema(description = "The user ID (token sub); left out while no account is linked.") UUID keycloakUserId) {
}
