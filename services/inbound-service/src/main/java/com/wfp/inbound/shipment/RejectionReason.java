package com.wfp.inbound.shipment;

/** The shared rejection reason codes (architecture/services/events.md). */
public enum RejectionReason {
    DAMAGED, DEFECTIVE, WRONG_ITEM, EXPIRED, MISSING_PARTS, NOT_LABELED, OTHER
}
