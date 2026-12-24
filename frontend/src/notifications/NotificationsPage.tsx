import { Alert, Badge, Button, Group, Select, Stack, Text, Title } from '@mantine/core';
import { useEffect } from 'react';
import { Link } from 'react-router-dom';
import type { PagedModel } from '../api/paging';
import { errorCorrelationId, errorMessage } from '../api/problemMessages';
import { useCurrentUser } from '../auth/useCurrentUser';
import { DataTable, type DataTableColumn } from '../components/DataTable';
import { singleFilter, useListState } from '../lists/useListState';
import { formatDateTime } from '../products/labels';
import {
  useMarkAllRead,
  useMarkRead,
  useNotifications,
  useUnreadCount,
  type Notification,
} from './api';
import { notificationLink } from './links';

const LIST_OPTIONS = {
  // The order is fixed by the API (newest first); no column is sortable and no sort is sent.
  defaultSort: { field: 'createdAt', direction: 'desc' },
  filters: { read: singleFilter(['false', 'true'] as const) },
} as const;

/** UC-ACTIVITY-007: the caller's notifications, newest first; mark one or all as read. */
export function NotificationsPage() {
  const roles = useCurrentUser()?.roles ?? [];
  const list = useListState(LIST_OPTIONS);
  const { read } = list.filters;
  const notifications = useNotifications({
    page: list.page,
    size: list.size,
    read: read === undefined ? undefined : read === 'true',
  });
  const unreadCount = useUnreadCount().data;
  const markRead = useMarkRead();
  const markAllRead = useMarkAllRead();
  const failure = markRead.error ?? markAllRead.error;
  const reference = failure ? errorCorrelationId(failure) : undefined;

  // Marking as read can empty the last page of the unread list: go back to the last one with rows.
  const data = notifications.data;
  const { state, onStateChange } = list.tableProps;
  const lastPage = data ? Math.max(data.page?.totalPages ?? 0, 1) - 1 : undefined;
  const beyondEnd =
    !notifications.isPlaceholderData && lastPage !== undefined && state.page > lastPage;
  useEffect(() => {
    if (beyondEnd) onStateChange({ ...state, page: lastPage });
  }, [beyondEnd, lastPage, state, onStateChange]);

  const reset = () => {
    markRead.reset();
    markAllRead.reset();
  };

  const columns: DataTableColumn<Notification>[] = [
    {
      accessor: 'title',
      title: 'Notification',
      render: (n) => (
        <Stack gap={2} style={{ overflowWrap: 'anywhere' }}>
          <Group gap="xs">
            <Text fw={n.read ? 400 : 700}>{n.title}</Text>
            {!n.read && <Badge size="sm">Unread</Badge>}
          </Group>
          <Text size="sm">{n.body}</Text>
          <Text size="xs" c="dimmed">
            {formatDateTime(n.createdAt)}
          </Text>
        </Stack>
      ),
    },
    {
      accessor: 'id',
      title: 'Actions',
      render: (n) => {
        const link = notificationLink(n, roles);
        return (
          <Group gap="xs" justify="flex-end">
            {link && (
              <Button
                component={Link}
                to={link.to}
                variant="subtle"
                aria-label={`${link.label}: ${n.title}`}
              >
                {link.label}
              </Button>
            )}
            {!n.read && (
              <Button
                variant="default"
                aria-label={`Mark as read: ${n.title}`}
                loading={markRead.isPending && markRead.variables === n.id}
                onClick={() => {
                  reset();
                  markRead.mutate(n.id);
                }}
              >
                Mark as read
              </Button>
            )}
          </Group>
        );
      },
    },
  ];

  return (
    <Stack>
      <Group justify="space-between">
        <Title order={2}>Notifications</Title>
        <Button
          loading={markAllRead.isPending}
          disabled={unreadCount === 0}
          onClick={() => {
            reset();
            markAllRead.mutate();
          }}
        >
          Mark all as read
        </Button>
      </Group>
      <Group>
        <Select
          label="Show"
          placeholder="All"
          clearable
          data={[
            { value: 'false', label: 'Unread' },
            { value: 'true', label: 'Read' },
          ]}
          value={read ?? null}
          onChange={(value) => list.setFilters({ read: (value ?? undefined) as typeof read })}
        />
      </Group>
      {failure && (
        <Alert color="red" title="Could not mark as read" role="alert">
          {errorMessage(failure)}
          {reference && ` (Reference: ${reference})`}
        </Alert>
      )}
      <DataTable
        label="Notifications"
        columns={columns}
        data={data as PagedModel<Notification> | undefined}
        isLoading={notifications.isLoading}
        isFetching={notifications.isFetching}
        error={notifications.error}
        onRetry={() => void notifications.refetch()}
        emptyTitle={
          read === 'false'
            ? 'No unread notifications'
            : read === 'true'
              ? 'No read notifications'
              : 'No notifications yet'
        }
        emptyAction={
          read === undefined ? undefined : (
            <Button variant="default" onClick={list.resetFilters}>
              Show all
            </Button>
          )
        }
        {...list.tableProps}
      />
    </Stack>
  );
}
