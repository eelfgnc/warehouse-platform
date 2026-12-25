package com.wfp.inventory.quarantine;

/** Status of a quarantine lot (data model, state machine 5.3). */
public enum LotStatus {
    AWAITING_DECISION, DISPOSAL_REQUESTED, RETURN_REQUESTED, DISPOSED, RETURNED
}
