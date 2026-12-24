package com.wfp.inventory.common.security;

import com.wfp.inventory.common.error.ApiException;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** Tenancy of the seller views, which sellers and admins share (api-conventions section 10). */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class SellerFilter {

    /**
     * The seller whose data the caller may read: a seller always the token's one (the parameter is ignored, even a
     * malformed one), an admin the {@code sellerId} parameter or, without it, {@code null} for every seller.
     */
    public static UUID of(CurrentUser user, String sellerIdParameter) {
        if (!user.isAdmin()) {
            return user.requireSellerId();
        }
        if (sellerIdParameter == null || sellerIdParameter.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(sellerIdParameter.strip());
        } catch (IllegalArgumentException e) {
            throw ApiException.invalidParameter("sellerId", "INVALID_FORMAT", "must be a UUID");
        }
    }
}
