package com.wfp.inventory.adjustment;

/** Why stock was adjusted. {@code DAMAGED} is read already, but no code writes it yet. */
public enum AdjustmentReason {
    COUNT_CORRECTION, LOST, FOUND, DAMAGED
}
