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
     * temporary password (UC-WAREHOUSE-010 step 5, BR-3). Returns the Keycloak user ID.
     *
     * @throws IdentityProviderException with a reason that holds no password, token or response body
     */
    UUID provision(Account account, String temporaryPassword);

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
