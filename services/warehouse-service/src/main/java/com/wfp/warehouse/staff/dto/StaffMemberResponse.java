package com.wfp.warehouse.staff.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.warehouse.staff.KeycloakSyncStatus;
import com.wfp.warehouse.staff.StaffRole;
import com.wfp.warehouse.staff.StaffStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** The detail of UC-WAREHOUSE-011. The sync error fields are left out for everybody but admins (TL-19). */
public record StaffMemberResponse(
        @Schema(requiredMode = REQUIRED) UUID id, @Schema(requiredMode = REQUIRED) String username,
        @Schema(requiredMode = REQUIRED) String firstName, @Schema(requiredMode = REQUIRED) String lastName,
        @Schema(requiredMode = REQUIRED) String email, @Schema(requiredMode = REQUIRED) StaffRole role,
        @Schema(requiredMode = REQUIRED) StaffStatus status, @Schema(requiredMode = REQUIRED) List<UUID> warehouseIds,
        @Schema(requiredMode = REQUIRED) KeycloakSyncStatus keycloakSyncStatus,
        UUID keycloakUserId, Instant activatedAt, Instant deactivatedAt,
        @Schema(requiredMode = REQUIRED) Instant createdAt, @Schema(requiredMode = REQUIRED) Instant updatedAt,
        @Schema(requiredMode = REQUIRED) long version, Instant lastSyncedAt,
        @Schema(description = "Admins only.") String lastErrorCode,
        @Schema(description = "Admins only.") String lastErrorMessage,
        @Schema(description = "Admins only.") Integer attempts) {
}
