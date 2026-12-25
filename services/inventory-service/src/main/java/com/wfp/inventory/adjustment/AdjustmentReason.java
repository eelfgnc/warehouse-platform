package com.wfp.inventory.adjustment;

/** Why stock was adjusted. {@code DAMAGED} moves the goods into a quarantine lot. */
public enum AdjustmentReason {
    COUNT_CORRECTION, LOST, FOUND, DAMAGED
}
