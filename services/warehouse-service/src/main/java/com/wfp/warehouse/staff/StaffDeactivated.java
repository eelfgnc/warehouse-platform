package com.wfp.warehouse.staff;

import java.util.UUID;

/** Application event, published in the transaction that deactivates a member. */
public record StaffDeactivated(UUID staffMemberId) {
}
