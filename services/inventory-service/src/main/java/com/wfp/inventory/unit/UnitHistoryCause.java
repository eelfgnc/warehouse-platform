package com.wfp.inventory.unit;

/**
 * The cause types a seller sees in a unit's history (UC-INVENTORY-002). Staff moves ({@code MOVE}) are not among
 * them: they are left out of the seller's history (PO-9).
 */
public enum UnitHistoryCause {
    PUT_AWAY, INSPECTION_REJECTED, RESERVED, RELEASED, PICKED, PACKED, SHIPPED, ADJUSTMENT, DISPOSAL, RETURN_SHIPPED
}
