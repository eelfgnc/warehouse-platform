package com.wfp.fulfillment.order.dto;

/** Why staff cancelled an order; the seller sees the code (TL-36). Inbound shipments have their own list. */
public enum CancellationReasonCode {
    ITEM_NOT_FOUND, ITEM_DAMAGED, SELLER_REQUEST, ADDRESS_ISSUE, OTHER
}
