import { ActionIcon, Indicator } from '@mantine/core';
import { Link } from 'react-router-dom';
import { useTouchMode } from '../auth/areaPath';
import { useCurrentUser } from '../auth/useCurrentUser';
import { useRefreshNotifications, useUnreadCount } from './api';
import { notificationsPath } from './paths';

/** Header entry to the notifications with the number of unread ones (UC-ACTIVITY-007). */
export function NotificationBell() {
  const user = useCurrentUser();
  const touch = useTouchMode();
  const refresh = useRefreshNotifications();
  // Without an answer there is no badge; the next poll tries again.
  const unread = useUnreadCount({ poll: true }).data ?? 0;

  return (
    <Indicator
      color="red"
      size={18}
      offset={4}
      disabled={unread === 0}
      label={unread > 99 ? '99+' : unread}
    >
      <ActionIcon
        component={Link}
        to={notificationsPath(touch, user?.roles ?? [])}
        onClick={() => void refresh()}
        variant="default"
        size={touch ? 44 : 36}
        aria-label={unread > 0 ? `Notifications, ${unread} unread` : 'Notifications'}
      >
        <svg
          aria-hidden="true"
          width="20"
          height="20"
          viewBox="0 0 24 24"
          fill="none"
          stroke="currentColor"
          strokeWidth="2"
          strokeLinecap="round"
          strokeLinejoin="round"
        >
          <path d="M6 8a6 6 0 0 1 12 0c0 7 3 9 3 9H3s3-2 3-9" />
          <path d="M10.3 21a1.94 1.94 0 0 0 3.4 0" />
        </svg>
      </ActionIcon>
    </Indicator>
  );
}
