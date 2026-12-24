package com.wfp.activity.notification.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/** Number of the caller's unread notifications. */
public record UnreadCountResponse(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long unreadCount) {
}
