import { Alert, Anchor, Button, Group, Select, Stack, Text, Title } from '@mantine/core';
import { Link, useNavigate } from 'react-router-dom';
import { errorMessage } from '../api/problemMessages';
import { DataTable, type DataTableColumn } from '../components/DataTable';
import { SellerName } from '../inbound/SellerName';
import { singleFilter, useListState } from '../lists/useListState';
import { formatDateTime } from '../products/labels';
import classes from '../staff/staff.module.css';
import { useWarehouses } from '../warehouses/api';
import { useTaskRights } from './access';
import { useAssignees, useTasks } from './api';
import { OPEN_STATUSES, STATUS_LABELS, TYPE_LABELS, TYPES } from './labels';
import { TASKS_PATH } from './links';
import { TaskStatusBadge } from './TaskBadges';
import type { TaskStatus, TaskSummary } from './types';

// "Open" is the default: what is still to be done.
const VIEWS = ['open', 'UNASSIGNED', 'ASSIGNED', 'IN_PROGRESS', 'COMPLETED', 'CANCELLED', 'all'];
type View = 'open' | TaskStatus | 'all';

const LIST_OPTIONS = {
  // UC-WAREHOUSE-025, TL-13
  defaultSort: { field: 'createdAt', direction: 'desc' },
  allowedSortFields: ['createdAt', 'assignedAt', 'type'],
  filters: {
    view: singleFilter(VIEWS as View[]),
    type: singleFilter(TYPES),
    warehouseId: singleFilter(),
    assigneeId: singleFilter(),
  },
} as const;

const UUID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;
const WAREHOUSE_SORT = ['code,asc'];
// an "all" entry instead of a clear button, which would be too small to touch
const ALL = '';

const statusesOf = (view: View): TaskStatus[] | undefined => {
  if (view === 'all') return undefined;
  return view === 'open' ? OPEN_STATUSES : [view];
};

const count = (n: number, noun: string) =>
  `${n.toLocaleString('en-US')} ${n === 1 ? noun : `${noun}s`}`;

/** UC-WAREHOUSE-025: a worker's own tasks, or the board of a manager or admin. */
export function TaskListPage() {
  const navigate = useNavigate();
  const rights = useTaskRights();
  const list = useListState(LIST_OPTIONS);
  const view = list.filters.view ?? 'open';
  const { type } = list.filters;
  // a hand-edited ID in the address would only be answered with an error
  const uuid = (value: string | undefined) => (UUID.test(value ?? '') ? value : undefined);
  const warehouseId = uuid(list.filters.warehouseId);
  const assigneeId = rights.manage ? uuid(list.filters.assigneeId) : undefined;
  const { page, size, sort } = list.query;
  const warehouses = useWarehouses(WAREHOUSE_SORT);
  const assignees = useAssignees(warehouseId, rights.manage);
  const tasks = useTasks({
    page,
    size,
    sort,
    status: statusesOf(view),
    type: type && [type],
    warehouseId,
    assigneeId,
  });
  // counted apart from the list, so that it shows whatever the list is filtered by
  const unassigned = useTasks(
    { page: 0, size: 1, status: ['UNASSIGNED'], warehouseId },
    rights.manage,
  );
  const unassignedCount = unassigned.data?.page.totalElements ?? 0;
  const filtered = Boolean(view !== 'open' || type || warehouseId || assigneeId);
  const codes = new Map(warehouses.data?.map((w) => [w.id, w.code]));
  const statusOptions = VIEWS.filter((v) => rights.manage || v !== 'UNASSIGNED').map((value) => ({
    value,
    label:
      value === 'open'
        ? 'Open tasks'
        : value === 'all'
          ? 'All tasks'
          : STATUS_LABELS[value as TaskStatus],
  }));

  const columns: DataTableColumn<TaskSummary>[] = [
    {
      accessor: 'type',
      title: 'Task',
      noWrap: true,
      sortable: true,
      render: (t) => (
        <Anchor
          component={Link}
          to={`${TASKS_PATH}/${t.id}`}
          className={classes.rowLink}
          onClick={(e: React.MouseEvent) => e.stopPropagation()}
        >
          {TYPE_LABELS[t.type]} {t.sourceNumber}
        </Anchor>
      ),
    },
    { accessor: 'status', title: 'Status', render: (t) => <TaskStatusBadge status={t.status} /> },
    {
      accessor: 'source',
      title: 'Contents',
      render: (t) =>
        t.source
          ? `${count(t.source.lineCount, 'line')}, ${count(t.source.totalQuantity, 'unit')}`
          : '-',
    },
    { accessor: 'sellerId', title: 'Seller', render: (t) => <SellerName sellerId={t.sellerId} /> },
    { accessor: 'warehouseId', title: 'Warehouse', render: (t) => codes.get(t.warehouseId) ?? '-' },
    ...(rights.manage
      ? [
          {
            accessor: 'assignee',
            title: 'Assignee',
            render: (t: TaskSummary) =>
              t.assignee?.displayName ?? (
                <Text c="orange.8" fw={700} span>
                  No worker
                </Text>
              ),
          },
        ]
      : []),
    {
      accessor: 'createdAt',
      title: 'Created',
      sortable: true,
      render: (t) => formatDateTime(t.createdAt),
    },
    {
      accessor: 'assignedAt',
      title: 'Assigned',
      sortable: true,
      render: (t) => (t.assignedAt ? formatDateTime(t.assignedAt) : '-'),
    },
  ];

  const failedLookup = warehouses.error ?? assignees.error;

  return (
    <Stack>
      <Title order={2}>{rights.manage ? 'Tasks' : 'My tasks'}</Title>
      {failedLookup && (
        <Alert color="red" role="alert" title="The filter choices could not be loaded">
          <Stack gap="xs" align="flex-start">
            {errorMessage(failedLookup)}
            <Button
              variant="default"
              onClick={() => {
                if (warehouses.error) void warehouses.refetch();
                if (assignees.error) void assignees.refetch();
              }}
            >
              Load them again
            </Button>
          </Stack>
        </Alert>
      )}
      {unassignedCount > 0 && view !== 'UNASSIGNED' && (
        <Alert color="orange" title="Tasks without a worker">
          <Group justify="space-between">
            {unassignedCount === 1
              ? '1 task is waiting to be assigned.'
              : `${unassignedCount.toLocaleString('en-US')} tasks are waiting to be assigned.`}
            <Button
              color="orange"
              variant="outline"
              onClick={() =>
                list.setFilters({ view: 'UNASSIGNED', assigneeId: undefined, type: undefined })
              }
            >
              Show unassigned
            </Button>
          </Group>
        </Alert>
      )}
      <Group align="flex-start">
        <Select
          label="Show"
          allowDeselect={false}
          data={statusOptions}
          value={view}
          onChange={(value) =>
            list.setFilters({ view: value === 'open' ? undefined : (value as View) })
          }
        />
        <Select
          label="Task type"
          allowDeselect={false}
          data={[
            { value: ALL, label: 'All types' },
            ...TYPES.map((value) => ({ value, label: TYPE_LABELS[value] })),
          ]}
          value={type ?? ALL}
          onChange={(value) => list.setFilters({ type: (value || undefined) as typeof type })}
        />
        {((warehouses.data?.length ?? 0) > 1 || warehouseId) && (
          <Select
            label="Warehouse"
            allowDeselect={false}
            data={[
              { value: ALL, label: 'All warehouses' },
              ...(warehouses.data ?? []).map((w) => ({
                value: w.id,
                label: `${w.code} - ${w.name}`,
              })),
            ]}
            value={warehouseId ?? ALL}
            // the chosen person may not work in the other warehouse
            onChange={(value) =>
              list.setFilters({ warehouseId: value || undefined, assigneeId: undefined })
            }
          />
        )}
        {rights.manage && (
          <Select
            label="Assignee"
            allowDeselect={false}
            searchable
            data={[
              { value: ALL, label: 'Anyone' },
              ...(assignees.data ?? []).map((m) => ({
                value: m.id,
                label: `${m.firstName} ${m.lastName}`,
              })),
            ]}
            value={assigneeId ?? ALL}
            onChange={(value) => list.setFilters({ assigneeId: value || undefined })}
          />
        )}
      </Group>
      <DataTable
        label="Tasks"
        columns={columns}
        data={tasks.data}
        isLoading={tasks.isLoading}
        // the regular refresh in the background does not cover the table
        isFetching={tasks.isPlaceholderData}
        error={tasks.error}
        onRetry={() => void tasks.refetch()}
        onRowClick={(t) => void navigate(`${TASKS_PATH}/${t.id}`)}
        emptyTitle={
          filtered
            ? 'No tasks match the filters'
            : rights.manage
              ? 'No open tasks'
              : 'You have no open tasks'
        }
        emptyDescription={filtered ? undefined : 'New tasks appear here by themselves.'}
        emptyAction={
          filtered ? (
            <Button variant="default" onClick={list.resetFilters}>
              Clear filters
            </Button>
          ) : undefined
        }
        {...list.tableProps}
      />
    </Stack>
  );
}
