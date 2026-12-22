package com.wfp.warehouse.common.security;

/**
 * Realm roles as they appear in the flat {@code roles} claim (ADR-0008, TL-4). Use in
 * {@code @PreAuthorize("hasRole('WAREHOUSE_MANAGER')")}. {@code SERVICE} is the technical role of the
 * client-credentials client of each backend service; it is only meant for {@code /internal/**}.
 */
public final class Roles {

    public static final String SELLER = "SELLER";
    public static final String WAREHOUSE_WORKER = "WAREHOUSE_WORKER";
    public static final String WAREHOUSE_MANAGER = "WAREHOUSE_MANAGER";
    public static final String ADMIN = "ADMIN";
    public static final String SERVICE = "SERVICE";

    private Roles() {
    }
}
