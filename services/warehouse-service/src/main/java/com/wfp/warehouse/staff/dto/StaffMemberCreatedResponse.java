package com.wfp.warehouse.staff.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.warehouse.staff.KeycloakSyncStatus;
import com.wfp.warehouse.staff.StaffRole;
import com.wfp.warehouse.staff.StaffStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;

/**
 * The answer to the create and the retry-provisioning request. Only the first answer of a creation carries
 * {@code temporaryPassword}; what is stored for an idempotent replay has none (UC-WAREHOUSE-010 BR-4).
 */
public record StaffMemberCreatedResponse(
        @Schema(requiredMode = REQUIRED) UUID id, @Schema(requiredMode = REQUIRED) String username,
        @Schema(requiredMode = REQUIRED) String firstName, @Schema(requiredMode = REQUIRED) String lastName,
        @Schema(requiredMode = REQUIRED) String email, @Schema(requiredMode = REQUIRED) StaffRole role,
        @Schema(requiredMode = REQUIRED) List<UUID> warehouseIds, @Schema(requiredMode = REQUIRED) StaffStatus status,
        @Schema(requiredMode = REQUIRED) KeycloakSyncStatus keycloakSyncStatus,
        @Schema(requiredMode = REQUIRED) long version,
        @Schema(description = "One-time password, shown only in the first answer of a creation; not part of a "
                + "replay or of the retry of a linked member.")
        String temporaryPassword) {

    public StaffMemberCreatedResponse withPassword(String password) {
        return new StaffMemberCreatedResponse(id, username, firstName, lastName, email, role, warehouseIds, status,
                keycloakSyncStatus, version, password);
    }

    /** Spring MVC writes response objects to its debug log. */
    @Override
    public String toString() {
        return "StaffMemberCreatedResponse[id=" + id + "]";
    }
}
