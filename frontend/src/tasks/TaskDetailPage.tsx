import { Alert, Anchor, Button, Group, Stack, Table, Title } from '@mantine/core';
import type { ReactNode } from 'react';
import { Link, useParams } from 'react-router-dom';
import { ApiError } from '../api/problem';
import { errorMessage } from '../api/problemMessages';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import { codeOf } from '../inbound/outcome';
import { SellerName } from '../inbound/SellerName';
import { useStaffNames } from '../orders/staffNames';
import { formatDateTime } from '../products/labels';
import { STAFF_SELLERS_PATH } from '../sellers/paths';
import classes from '../staff/staff.module.css';
import { useWarehouses } from '../warehouses/api';
import { useTaskRights } from './access';
import { AssignTaskAction } from './AssignTaskAction';
import { useOwnStaffMember, useStartTask, useTask } from './api';
import { humanize, isOpenStatus, REASON_LABELS, TYPE_LABELS } from './labels';
import { taskLink, TASKS_PATH } from './links';
import { TaskStatusBadge } from './TaskBadges';
import { TaskSourceDetails } from './TaskSourceDetails';
import type { Task, TaskAssignment } from './types';

const WAREHOUSE_SORT = ['code,asc'];

/** The API names users only by ID; a name is found for managers and admins. */
type UserName = (userId: string) => string;

function headerRows(t: Task, warehouse: string, userName: UserName): [string, ReactNode][] {
  const rows: [string, ReactNode][] = [
    ['Warehouse', warehouse],
    [
      'Seller',
      <Anchor
        component={Link}
        to={`${STAFF_SELLERS_PATH}/${t.sellerId}`}
        className={classes.rowLink}
      >
        <SellerName sellerId={t.sellerId} />
      </Anchor>,
    ],
    ['Assignee', t.assignee?.displayName ?? 'No worker'],
    ['Created', formatDateTime(t.createdAt)],
  ];
  if (t.assignedAt) rows.push(['Assigned', formatDateTime(t.assignedAt)]);
  if (t.startedAt) rows.push(['Started', formatDateTime(t.startedAt)]);
  if (t.completedAt) {
    const by = t.completedByUserId ? ` by ${userName(t.completedByUserId)}` : '';
    rows.push(['Completed', `${formatDateTime(t.completedAt)}${by}`]);
  }
  if (t.cancelledAt) rows.push(['Cancelled', formatDateTime(t.cancelledAt)]);
  if (t.cancelReason) rows.push(['Cancellation reason', humanize(t.cancelReason)]);
  return rows;
}

function History({ entries, userName }: { entries: TaskAssignment[]; userName: UserName }) {
  return (
    <Table.ScrollContainer minWidth={600}>
      <Table withTableBorder striped aria-label="Assignment history">
        <Table.Thead>
          <Table.Tr>
            <Table.Th>Time</Table.Th>
            <Table.Th>From</Table.Th>
            <Table.Th>To</Table.Th>
            <Table.Th>Reason</Table.Th>
            <Table.Th>Changed by</Table.Th>
          </Table.Tr>
        </Table.Thead>
        <Table.Tbody>
          {entries.map((e) => (
            <Table.Tr key={`${e.changedAt}-${e.from?.staffMemberId}-${e.to?.staffMemberId}`}>
              <Table.Td>{formatDateTime(e.changedAt)}</Table.Td>
              <Table.Td>{e.from?.displayName ?? '-'}</Table.Td>
              <Table.Td>{e.to?.displayName ?? 'No worker'}</Table.Td>
              <Table.Td>{REASON_LABELS[e.reason] ?? e.reason}</Table.Td>
              <Table.Td>{e.changedByUserId ? userName(e.changedByUserId) : 'System'}</Table.Td>
            </Table.Tr>
          ))}
        </Table.Tbody>
      </Table>
    </Table.ScrollContainer>
  );
}

/** UC-WAREHOUSE-025, detail, with the actions of UC-WAREHOUSE-026 and 027. */
export function TaskDetailPage() {
  const { taskId = '' } = useParams();
  return <TaskDetail key={taskId} taskId={taskId} />;
}

function TaskDetail({ taskId }: { taskId: string }) {
  const rights = useTaskRights();
  const query = useTask(taskId);
  const me = useOwnStaffMember(rights.needsOwnId);
  const start = useStartTask(taskId);
  const task = query.data;
  const warehouse = useWarehouses(WAREHOUSE_SORT).data?.find((w) => w.id === task?.warehouseId);

  const userName = useStaffNames(
    [
      task?.completedByUserId,
      ...(task?.assignmentHistory.map((e) => e.changedByUserId) ?? []),
    ].filter((id) => id !== undefined),
  );

  const back = (
    <Button component={Link} to={TASKS_PATH} variant="default">
      Back to tasks
    </Button>
  );

  // Given to someone else while the page was open: what is still cached must not be worked on.
  const gone = query.error instanceof ApiError && query.error.httpStatus === 404;
  if (task && gone) {
    return (
      <Stack align="flex-start">
        <Alert color="orange" role="alert" title="This task is no longer available">
          It may have been given to someone else.
        </Alert>
        {back}
      </Stack>
    );
  }
  if (!task) {
    return query.error ? (
      <Stack align="flex-start">
        <ErrorState message={errorMessage(query.error)} onRetry={() => void query.refetch()} />
        {back}
      </Stack>
    ) : (
      <LoadingState />
    );
  }

  const mine =
    rights.work &&
    task.assignee !== undefined &&
    (!rights.needsOwnId || task.assignee.staffMemberId === me.data?.id);
  const link = taskLink(task, rights.work);
  const canStart = mine && task.status === 'ASSIGNED';
  // Started twice (two devices, a lost answer): nothing went wrong if it is started and mine.
  const startedBefore = codeOf(start.error) === 'TASK_ALREADY_STARTED';
  const startFailed = start.isError && !startedBefore && task.status === 'ASSIGNED';

  return (
    <Stack>
      <Group justify="space-between">
        <Group>
          <Title order={2}>
            {TYPE_LABELS[task.type]} {task.sourceNumber}
          </Title>
          <TaskStatusBadge status={task.status} />
        </Group>
        <Group>
          {back}
          {rights.manage && <AssignTaskAction task={task} />}
          {canStart && (
            // a second tap while the first one is on its way does nothing
            <Button loading={start.isPending} onClick={() => start.mutate()}>
              Start task
            </Button>
          )}
          {link && (
            <Button component={Link} to={link.to} variant={canStart ? 'default' : 'filled'}>
              {link.label}
            </Button>
          )}
        </Group>
      </Group>
      {query.error && (
        <Alert color="red" role="alert" title="Could not refresh the task">
          <Stack gap="xs" align="flex-start">
            {errorMessage(query.error)}
            <Button variant="default" onClick={() => void query.refetch()}>
              Try again
            </Button>
          </Stack>
        </Alert>
      )}
      {me.error && (
        <Alert color="red" role="alert" title="We could not check whether this task is yours">
          <Stack gap="xs" align="flex-start">
            {errorMessage(me.error)}
            <Button variant="default" onClick={() => void me.refetch()}>
              Check again
            </Button>
          </Stack>
        </Alert>
      )}
      {startedBefore && isOpenStatus(task.status) && (
        <Alert color="blue" role="alert">
          This task had already been started. You can carry on.
        </Alert>
      )}
      {startFailed && (
        <Alert color="red" role="alert" title="The task was not started">
          {errorMessage(start.error)}
        </Alert>
      )}
      {task.status === 'UNASSIGNED' && (
        <Alert color="orange" title="No worker">
          Nobody works on this task yet.
        </Alert>
      )}
      {!isOpenStatus(task.status) && (
        <Alert color="blue" role="alert">
          {task.status === 'COMPLETED'
            ? 'This task is completed. There is nothing left to do.'
            : 'This task was cancelled. Do not work on it.'}
        </Alert>
      )}
      <Table variant="vertical" withTableBorder>
        <Table.Tbody>
          {headerRows(
            task,
            warehouse ? `${warehouse.code} - ${warehouse.name}` : task.warehouseId,
            userName,
          ).map(([label, value]) => (
            <Table.Tr key={label}>
              <Table.Th w={220}>{label}</Table.Th>
              <Table.Td>{value}</Table.Td>
            </Table.Tr>
          ))}
        </Table.Tbody>
      </Table>
      {task.source && <TaskSourceDetails source={task.source} />}
      <Title order={3}>Assignment history</Title>
      {task.assignmentHistory.length > 0 ? (
        <History entries={task.assignmentHistory} userName={userName} />
      ) : (
        'Nobody has been assigned yet.'
      )}
    </Stack>
  );
}
