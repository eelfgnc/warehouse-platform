package com.wfp.inventory.lowstock;

/** Stored per threshold; an event is published only when it changes, so one per crossing (UC-INVENTORY-018 BR-3). */
public enum AlertState {
    OK,
    LOW;

    /** UC-INVENTORY-018 BR-2. */
    static AlertState of(int available, int threshold) {
        return available < threshold ? LOW : OK;
    }
}
