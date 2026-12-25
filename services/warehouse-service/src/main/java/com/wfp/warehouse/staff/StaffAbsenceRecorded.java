package com.wfp.warehouse.staff;

import java.util.UUID;

/** Application event, published in the transaction that records an absence. */
public record StaffAbsenceRecorded(UUID staffMemberId) {
}
