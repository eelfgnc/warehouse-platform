package com.wfp.warehouse.support;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.util.Date;
import java.util.List;
import java.util.UUID;

/** Builds signed access tokens with the claims of ADR-0008 / ADR-0017. */
public final class TestTokens {

    public static final UUID USER_ID = UUID.fromString("0198c3a0-0000-7000-8000-000000000001");
    public static final UUID SELLER_ID = UUID.fromString("0198c3a0-0000-7000-8000-0000000000a1");

    private TestTokens() {
    }

    public static final UUID WAREHOUSE_ID = UUID.fromString("0198c3a0-0000-7000-8000-0000000000b1");

    /** A token as Keycloak issues it for these roles: seller_id only for sellers, warehouse_ids only for staff. */
    public static String bearer(String... roles) {
        var list = List.of(roles);
        boolean staff = list.contains("WAREHOUSE_WORKER") || list.contains("WAREHOUSE_MANAGER");
        return "Bearer " + token(USER_ID.toString(), list, list.contains("SELLER") ? SELLER_ID.toString() : null,
                staff ? List.of(WAREHOUSE_ID.toString()) : null);
    }

    public static String token(String sub, List<String> roles, String sellerId, List<String> warehouseIds) {
        try {
            JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder().subject(sub)
                    .expirationTime(new Date(System.currentTimeMillis() + 300_000)).claim("roles", roles);
            if (sellerId != null) {
                claims.claim("seller_id", sellerId);
            }
            if (warehouseIds != null) {
                claims.claim("warehouse_ids", warehouseIds);
            }
            SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims.build());
            jwt.sign(new RSASSASigner(TestSecurityConfig.PRIVATE_KEY));
            return jwt.serialize();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
