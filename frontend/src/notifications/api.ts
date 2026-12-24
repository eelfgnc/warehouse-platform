import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useMemo } from 'react';
import { useAuth } from 'react-oidc-context';
import { createApiClient } from '../api/client';
import type { components, paths } from '../api/generated/activity-service';
import { unwrap } from '../api/problem';

export type Notification = components['schemas']['NotificationResponse'];
export type NotificationListQuery = NonNullable<
  paths['/api/v1/notifications']['get']['parameters']['query']
>;

/** The polling interval of the unread badge (issue #132). */
export const UNREAD_POLL_INTERVAL_MS = 60_000;

const keys = {
  all: ['notifications'] as const,
  unreadCount: ['notifications', 'unread-count'] as const,
  list: (query: NotificationListQuery) => ['notifications', 'list', query] as const,
};

function useActivityApi() {
  const token = useAuth().user?.access_token;
  // The generated paths already contain /api/v1.
  return useMemo(() => createApiClient<paths>(() => token, window.location.origin), [token]);
}

/**
 * UC-ACTIVITY-007: number of unread notifications of the caller. Only the bell polls: every observer
 * with an interval runs its own timer.
 */
export function useUnreadCount({ poll = false } = {}) {
  const api = useActivityApi();
  return useQuery({
    queryKey: keys.unreadCount,
    queryFn: async ({ signal }) =>
      unwrap(await api.GET('/api/v1/notifications/unread-count', { signal })).unreadCount ?? 0,
    refetchInterval: poll && UNREAD_POLL_INTERVAL_MS,
  });
}

export function useNotifications(query: NotificationListQuery) {
  const api = useActivityApi();
  return useQuery({
    queryKey: keys.list(query),
    queryFn: async ({ signal }) =>
      unwrap(await api.GET('/api/v1/notifications', { params: { query }, signal })),
    placeholderData: (previous) => previous,
  });
}

/** Loads the lists and the unread count again. */
export function useRefreshNotifications() {
  const client = useQueryClient();
  return () => client.invalidateQueries({ queryKey: keys.all });
}

export function useMarkRead() {
  const api = useActivityApi();
  const refresh = useRefreshNotifications();
  return useMutation({
    mutationFn: async (notificationId: string) =>
      unwrap(
        await api.POST('/api/v1/notifications/{notificationId}/mark-read', {
          params: { path: { notificationId } },
        }),
      ),
    // also after a failure: a 404 means the notification is gone, so the list is outdated
    onSettled: refresh,
  });
}

export function useMarkAllRead() {
  const api = useActivityApi();
  const client = useQueryClient();
  const refresh = useRefreshNotifications();
  return useMutation({
    mutationFn: async () => unwrap(await api.POST('/api/v1/notifications/mark-all-read')),
    onSuccess: async ({ unreadCount }) => {
      // a poll that is still running would bring back the old number
      await client.cancelQueries({ queryKey: keys.unreadCount });
      client.setQueryData(keys.unreadCount, unreadCount);
    },
    onSettled: refresh,
  });
}
