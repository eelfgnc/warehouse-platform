package com.wfp.activity.notification;

import com.wfp.activity.common.error.dto.ProblemResponse;
import com.wfp.activity.common.security.CurrentUserProvider;
import com.wfp.activity.notification.dto.NotificationResponse;
import com.wfp.activity.notification.dto.UnreadCountResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.web.PagedModel;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The caller's notifications (UC-ACTIVITY-007). Every authenticated user, also one without a role (TL-10); the
 * recipient comes from the token only (BR-1), so no parameter selects an audience.
 */
@RestController
@RequestMapping("/api/v1/notifications")
@Tag(name = "notifications")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class NotificationController {

    /** Largest page index that cannot overflow {@code page * size} for size <= 100. */
    private static final int MAX_PAGE = 21_474_836;
    private static final String PROBLEM = "application/problem+json";
    /** The technical role of other services is not a user. */
    private static final String USER = "isAuthenticated() and !hasRole('SERVICE')";

    private final NotificationService notifications;
    private final CurrentUserProvider currentUser;

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(USER)
    @Operation(operationId = "listNotifications", summary = "List my notifications",
            description = "Newest first (createdAt, then ID). The read filter and the read state are the caller's own.")
    @ApiResponse(responseCode = "200", description = "A page of notifications", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid query parameter (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "ACCESS_DENIED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    PagedModel<NotificationResponse> list(@RequestParam(required = false) Boolean read,
            @RequestParam(defaultValue = "0") @Min(0) @Max(MAX_PAGE) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return new PagedModel<>(notifications.list(currentUser.require(), read, PageRequest.of(page, size)));
    }

    @GetMapping(value = "/unread-count", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(USER)
    @Operation(operationId = "getUnreadNotificationCount", summary = "Count my unread notifications")
    @ApiResponse(responseCode = "200", description = "The number of unread notifications",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = UnreadCountResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "ACCESS_DENIED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    UnreadCountResponse unreadCount() {
        return notifications.unreadCount(currentUser.require());
    }

    @PostMapping(value = "/{notificationId}/mark-read", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(USER)
    @Operation(operationId = "markNotificationRead", summary = "Mark a notification as read",
            description = "Repeating the call changes nothing and returns the same readAt.")
    @ApiResponse(responseCode = "200", description = "The notification, read",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = NotificationResponse.class)))
    @ApiResponse(responseCode = "400", description = "notificationId is not a UUID (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "ACCESS_DENIED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Unknown, or not addressed to the caller (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    NotificationResponse markRead(@PathVariable UUID notificationId) {
        return notifications.markRead(currentUser.require(), notificationId);
    }

    @PostMapping(value = "/mark-all-read", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(USER)
    @Operation(operationId = "markAllNotificationsRead", summary = "Mark all my notifications as read",
            description = "Returns the unread count after the call; it is above zero only if notifications arrived meanwhile.")
    @ApiResponse(responseCode = "200", description = "The number of unread notifications left",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = UnreadCountResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "ACCESS_DENIED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    UnreadCountResponse markAllRead() {
        return notifications.markAllRead(currentUser.require());
    }
}
