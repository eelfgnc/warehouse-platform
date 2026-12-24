package com.wfp.fulfillment.common.security;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;

/**
 * Maps the flat {@code roles} claim to {@code ROLE_*} authorities (ADR-0008) and parses {@code sub},
 * {@code seller_id} and {@code warehouse_ids} once. A token with malformed identifiers, or a seller token
 * without {@code seller_id}, is rejected here, so it goes through the normal entry point (401 problem details).
 */
public class JwtAuthConverter implements Converter<Jwt, CurrentUserAuthentication> {

    @Override
    public CurrentUserAuthentication convert(Jwt jwt) {
        // Keycloak also puts its own default roles (offline_access, ...) in the claim: they mean nothing here and
        // must not appear as actorRoles in audit events.
        Set<String> roles = new HashSet<>(Roles.ALL);
        List<String> granted = jwt.getClaimAsStringList("roles");
        roles.retainAll(granted == null ? List.of() : granted);
        UUID sellerId = jwt.hasClaim("seller_id") ? uuid(jwt.getClaimAsString("seller_id")) : null;
        Set<UUID> warehouseIds = new HashSet<>();
        List<String> claim = jwt.getClaimAsStringList("warehouse_ids");
        if (claim != null) {
            claim.forEach(v -> warehouseIds.add(uuid(v)));
        }
        if (roles.contains(Roles.SELLER) && !roles.contains(Roles.ADMIN) && sellerId == null) {
            throw new InvalidBearerTokenException("A seller token must carry seller_id");
        }
        CurrentUser user = new CurrentUser(uuid(jwt.getSubject()), sellerId, Set.copyOf(roles), Set.copyOf(warehouseIds));
        List<GrantedAuthority> authorities = roles.stream()
                .<GrantedAuthority>map(role -> new SimpleGrantedAuthority("ROLE_" + role)).toList();
        return new CurrentUserAuthentication(jwt, authorities, user);
    }

    private static UUID uuid(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new InvalidBearerTokenException("Token contains an invalid identifier claim");
        }
    }
}
