package com.wfp.inventory.quarantine;

/** The shared rejection reason codes (architecture/services/events.md, single definition). */
public enum RejectionReason {
    DAMAGED, DEFECTIVE, WRONG_ITEM, EXPIRED, MISSING_PARTS, NOT_LABELED, OTHER
}
