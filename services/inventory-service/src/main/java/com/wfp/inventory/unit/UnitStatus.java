package com.wfp.inventory.unit;

/** Status of a serialized unit (data model, state machine 5.2). */
public enum UnitStatus {
    AVAILABLE, RESERVED, PICKED, PACKED, SHIPPED, QUARANTINED, DISPOSED, RETURNED_TO_SELLER, LOST
}
