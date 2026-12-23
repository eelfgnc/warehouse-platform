package com.wfp.seller.provisioning;

import java.util.UUID;

/** Gives a login account the access of a seller. */
interface SellerAccessGranter {

    /**
     * Writes the complete desired state of one user: attribute {@code seller_id} and realm role {@code SELLER}.
     * Repeating it is harmless.
     *
     * @throws ProvisioningException with a short technical reason that contains no secrets
     */
    void grant(UUID keycloakUserId, UUID sellerId);

    class ProvisioningException extends RuntimeException {
        ProvisioningException(String reason) {
            super(reason);
        }
    }
}
