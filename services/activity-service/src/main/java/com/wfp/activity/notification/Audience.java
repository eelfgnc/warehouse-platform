package com.wfp.activity.notification;

import com.wfp.activity.common.security.Roles;
import java.util.UUID;

/**
 * Who a notification is for: the {@code audience_*} columns. A notification is stored once per audience; the
 * recipients are whoever presents a matching token when reading (see {@link AudienceKeys}), so users who join a
 * seller or become Admin later see it too, until it is purged.
 */
record Audience(String type, UUID userId, UUID sellerId, String role) {

    static Audience user(UUID userId) {
        return new Audience("USER", userId, null, null);
    }

    /** All users of the seller. */
    static Audience seller(UUID sellerId) {
        return new Audience("SELLER", null, sellerId, null);
    }

    static Audience admins() {
        return new Audience("ROLE", null, null, Roles.ADMIN);
    }
}
