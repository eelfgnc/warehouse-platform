package com.wfp.inventory.availability.dto;

/** Why a product keeps an order from being shipped (TL-32). */
public enum ShortageReason {
    PRODUCT_INACTIVE,
    INSUFFICIENT_STOCK,
    NOT_IN_SINGLE_WAREHOUSE
}
