package com.wfp.activity.notification;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * The notification types that are created from events (UC-ACTIVITY-004 and 005) or by a reminder (006), each with the resource type its link
 * points to. Title and body of a type are in {@code notification-messages.properties}. The values are the ones
 * allowed by {@code ck_notification_type} and {@code ck_notification_link_resource_type}.
 */
@Getter
@RequiredArgsConstructor
enum NotificationType {

    SELLER_APPLICATION_SUBMITTED("SELLER_APPLICATION"),
    SELLER_APPLICATION_APPROVED("SELLER_APPLICATION"),
    SELLER_APPLICATION_REJECTED("SELLER_APPLICATION"),
    INBOUND_COUNT_DIFFERENCE("INBOUND_SHIPMENT"),
    INBOUND_COMPLETED("INBOUND_SHIPMENT"),
    QUARANTINE_DECISION_NEEDED("QUARANTINE_LOT"),
    QUARANTINE_DECISION_REMINDER("QUARANTINE_LOT"),
    QUARANTINE_LOT_DISPOSED("QUARANTINE_LOT"),
    LOW_STOCK("PRODUCT"),
    STOCK_ADJUSTED("PRODUCT"),
    FULFILLMENT_ORDER_ON_HOLD("FULFILLMENT_ORDER"),
    FULFILLMENT_ORDER_SHIPPED("FULFILLMENT_ORDER"),
    TASK_ASSIGNED("TASK"),
    TASK_WITHOUT_WORKER("TASK");

    private final String linkResourceType;
}
