package com.wfp.warehouse.staff;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** A {@code staff_member} row with its memberships and its {@code keycloak_sync_job}. */
record StaffRecord(UUID id, UUID keycloakUserId, String username, String firstName, String lastName, String email,
                   StaffRole role, StaffStatus status, Instant activatedAt, Instant deactivatedAt, Instant createdAt,
                   Instant updatedAt, long version, List<UUID> warehouseIds, KeycloakSyncStatus syncStatus,
                   Instant lastSyncedAt, String lastErrorCode, String lastErrorMessage, int attempts) {
}
