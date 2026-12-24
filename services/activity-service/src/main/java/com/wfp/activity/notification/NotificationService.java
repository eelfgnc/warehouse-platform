package com.wfp.activity.notification;

import com.wfp.activity.common.error.ApiException;
import com.wfp.activity.common.security.CurrentUser;
import com.wfp.activity.notification.dto.NotificationResponse;
import com.wfp.activity.notification.dto.UnreadCountResponse;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Reading and marking the caller's notifications (UC-ACTIVITY-007). */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class NotificationService {

    private final NotificationRepository repository;

    /** One snapshot, so the page and its total agree while notifications arrive. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Page<NotificationResponse> list(CurrentUser user, Boolean read, Pageable pageable) {
        List<String> keys = AudienceKeys.of(user);
        var content = repository.find(user.userId(), keys, read, pageable.getPageSize(), pageable.getOffset());
        return new PageImpl<>(content, pageable, repository.count(user.userId(), keys, read));
    }

    @Transactional(readOnly = true)
    UnreadCountResponse unreadCount(CurrentUser user) {
        return new UnreadCountResponse(repository.count(user.userId(), AudienceKeys.of(user), false));
    }

    /** {@code 404} for a notification of another audience, so it is not revealed (UC-ACTIVITY-007 E1). */
    @Transactional
    NotificationResponse markRead(CurrentUser user, UUID id) {
        List<String> keys = AudienceKeys.of(user);
        repository.markRead(user.userId(), keys, id);
        return repository.findById(user.userId(), keys, id)
                .orElseThrow(() -> ApiException.notFound("The notification was not found."));
    }

    /** The count is taken after the insert (TL-20). */
    @Transactional
    UnreadCountResponse markAllRead(CurrentUser user) {
        List<String> keys = AudienceKeys.of(user);
        repository.markAllRead(user.userId(), keys);
        return new UnreadCountResponse(repository.count(user.userId(), keys, false));
    }
}
