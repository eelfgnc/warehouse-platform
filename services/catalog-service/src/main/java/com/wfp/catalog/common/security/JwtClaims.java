package com.wfp.catalog.common.security;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.oauth2.jwt.Jwt;

/** Reads the claims of ADR-0008 / ADR-0017 from a validated JWT. */
final class JwtClaims {

    private JwtClaims() {
    }

    static CurrentUser toCurrentUser(Jwt jwt) {
        return new CurrentUser(
                uuid(jwt.getSubject()),
                jwt.hasClaim("seller_id") ? uuid(jwt.getClaimAsString("seller_id")) : null,
                roles(jwt),
                uuids(jwt.getClaimAsStringList("warehouse_ids")));
    }

    static Set<String> roles(Jwt jwt) {
        List<String> roles = jwt.getClaimAsStringList("roles");
        return roles == null ? Set.of() : Set.copyOf(roles);
    }

    private static Set<UUID> uuids(List<String> values) {
        Set<UUID> result = new HashSet<>();
        if (values != null) {
            values.forEach(v -> result.add(uuid(v)));
        }
        return Set.copyOf(result);
    }

    private static UUID uuid(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new BadCredentialsException("Token contains an invalid identifier claim");
        }
    }
}
