package com.wfp.inbound.shipment;

/** Why staff cancel a shipment (TL-33). The seller sees the code. */
public enum CancelReasonCode {
    NOT_ARRIVED, SELLER_REQUEST, DAMAGED_IN_TRANSIT, OTHER
}
