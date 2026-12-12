package com.wfp.catalog.common.security;

/** Realm roles of ADR-0008 as they appear in the flat {@code roles} claim. Use in {@code @PreAuthorize("hasRole('SELLER')")}. */
public final class Roles {

    public static final String SELLER = "SELLER";
    public static final String WAREHOUSE_WORKER = "WAREHOUSE_WORKER";
    public static final String WAREHOUSE_MANAGER = "WAREHOUSE_MANAGER";
    public static final String ADMIN = "ADMIN";

    private Roles() {
    }
}
