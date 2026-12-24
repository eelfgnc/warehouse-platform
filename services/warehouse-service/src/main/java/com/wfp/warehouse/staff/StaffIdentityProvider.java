package com.wfp.warehouse.staff;

import java.util.List;
import java.util.UUID;

/** The Keycloak side of a staff account (ADR-0017 B). */
interface StaffIdentityProvider {

    /** What the Keycloak user of a staff member has to look like. */
    record Account(UUID staffMemberId, String username, String firstName, String lastName, String email,
                   StaffRole role, List<UUID> warehouseIds) {
    }

    /**
     * Creates the user, or links the one that already carries this staff member's marker, and sets the role and a
     * temporary password (UC-WAREHOUSE-010 step 5, BR-3). Returns the Keycloak user ID. Another user with this
     * member's marker, left behind by a failed attempt under a former username, is deleted first.
     *
     * @throws IdentityProviderException with a reason that holds no password, token or response body
     */
    UUID provision(Account account, String temporaryPassword);

    /**
     * Sets a temporary password for the linked user and ends all its sessions (UC-WAREHOUSE-015). A user without the
     * member's marker is not touched.
     *
     * @throws IdentityProviderException with a reason that holds no password, token or response body
     */
    void resetPassword(UUID keycloakUserId, UUID staffMemberId, String temporaryPassword);

    /**
     * Writes the whole desired state to the linked user: enabled, names, e-mail, exactly the one staff role,
     * {@code warehouse_ids} and the marker. A disabled user also loses all its sessions (UC-WAREHOUSE-017). The
     * username of the account is not written.
     *
     * @throws IdentityProviderException with a reason that holds no token or response body
     */
    void sync(UUID keycloakUserId, Account account, boolean enabled);

    class IdentityProviderException extends RuntimeException {

        static final String USERNAME_TAKEN = "USERNAME_TAKEN";
        static final String EMAIL_TAKEN = "EMAIL_TAKEN";
        static final String UNAVAILABLE = "IDENTITY_PROVIDER_UNAVAILABLE";

        private final String code;

        IdentityProviderException(String code, String reason) {
            super(reason);
            this.code = code;
        }

        String code() {
            return code;
        }
    }
}
