package com.wfp.inventory.unit;

/** Every cause of a unit history entry, as staff see it: those of {@link UnitHistoryCause} and stock moves. */
public enum StaffUnitHistoryCause {
    PUT_AWAY, INSPECTION_REJECTED, RESERVED, RELEASED, PICKED, PACKED, SHIPPED, ADJUSTMENT, DISPOSAL, RETURN_SHIPPED,
    MOVE
}
