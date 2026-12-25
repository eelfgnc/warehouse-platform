package com.wfp.inventory.adjustment.dto;

/** The reasons of a new adjustment; each name is one of {@code AdjustmentReason}. */
public enum RequestedReason {
    COUNT_CORRECTION, LOST, FOUND, DAMAGED
}
