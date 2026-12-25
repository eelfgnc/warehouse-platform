import { Alert, Button, Group, Loader, Modal, Select, Stack, Text } from '@mantine/core';
import { useForm } from '@mantine/form';
import { notifications } from '@mantine/notifications';
import { useState } from 'react';
import { applyProblemToForm } from '../api/problemForm';
import { errorMessage } from '../api/problemMessages';
import { codeOf, isUnconfirmed } from '../inbound/outcome';
import { useActionDialog } from '../inbound/useActionDialog';
import { ROLE_LABELS } from '../staff/labels';
import { useAssignees, useAssignTask } from './api';
import { isOpenStatus, TYPE_LABELS } from './labels';
import type { Task } from './types';

const STALE_MESSAGE =
  'This task changed in the meantime. Close this dialog, check the task and try again.';
const MESSAGES: Partial<Record<string, string>> = {
  CONCURRENT_MODIFICATION: STALE_MESSAGE,
  INVALID_STATE_TRANSITION: 'This task is completed or cancelled, so it cannot be assigned.',
};

/**
 * UC-WAREHOUSE-027: gives the task to an active staff member of its warehouse. Stays mounted in
 * every status: an open dialog must survive a change of the status.
 */
export function AssignTaskAction({ task }: { task: Task }) {
  const dialog = useActionDialog(task);
  const assign = useAssignTask(task.id);
  const assignees = useAssignees(task.warehouseId, dialog.opened);
  const [errors, setErrors] = useState<string[]>([]);
  const [unconfirmed, setUnconfirmed] = useState(false);
  const members = assignees.data ?? [];
  const form = useForm<{ assigneeStaffMemberId: string }>({
    initialValues: { assigneeStaffMemberId: '' },
    // someone who has left the list (deactivated) must be chosen again
    validate: {
      assigneeStaffMemberId: (value) =>
        members.some((m) => m.id === value) ? null : 'Select a person',
    },
  });
  const assignable = isOpenStatus(task.status);
  const stale = dialog.stale && !assign.isSuccess && !assign.isPending;
  const action = task.assignee ? 'Reassign' : 'Assign';

  const chosen = members.find((m) => m.id === form.values.assigneeStaffMemberId);

  const confirm = form.onSubmit(async ({ assigneeStaffMemberId }) => {
    setErrors([]);
    try {
      const saved = await assign.mutateAsync({
        assigneeStaffMemberId,
        version: dialog.seen.version,
      });
      dialog.close();
      form.reset();
      notifications.show({
        message: `The task is assigned to ${saved.assignee?.displayName ?? 'the selected person'}.`,
      });
    } catch (error) {
      setUnconfirmed(isUnconfirmed(error));
      const messages = applyProblemToForm(form, error, ['assigneeStaffMemberId']);
      const own = MESSAGES[codeOf(error) ?? ''];
      setErrors(own ? [own] : messages);
    }
  });

  return (
    <>
      {assignable && (
        <Button
          variant={task.assignee ? 'default' : 'filled'}
          onClick={() => {
            form.reset();
            assign.reset();
            setErrors([]);
            dialog.open();
          }}
        >
          {action}
        </Button>
      )}
      <Modal
        opened={dialog.opened}
        onClose={() => {
          if (!assign.isPending) dialog.close();
        }}
        title={`${dialog.seen.assignee ? 'Reassign' : 'Assign'} ${TYPE_LABELS[task.type]} ${task.sourceNumber}`}
        closeButtonProps={{ size: 'xl', 'aria-label': 'Close dialog' }}
      >
        <form onSubmit={confirm} noValidate>
          <Stack>
            {errors.length > 0 && (
              <Alert
                color="red"
                role="alert"
                title={
                  unconfirmed
                    ? 'We could not confirm that the task was assigned'
                    : 'The task was not assigned'
                }
              >
                <Stack gap="xs">
                  {errors.map((message) => (
                    <span key={message}>{message}</span>
                  ))}
                </Stack>
              </Alert>
            )}
            {stale && !errors.includes(STALE_MESSAGE) && (
              <Alert color="blue" role="alert">
                {STALE_MESSAGE}
              </Alert>
            )}
            <Text>
              {task.assignee
                ? `Assigned to ${task.assignee.displayName}.`
                : 'Nobody works on this task yet.'}
            </Text>
            {assignees.isLoading && (
              <Group role="status">
                <Loader size="sm" />
                <Text>Loading staff members...</Text>
              </Group>
            )}
            {assignees.error && (
              <Alert color="red" role="alert" title="The staff members could not be loaded">
                <Stack gap="xs" align="flex-start">
                  {errorMessage(assignees.error)}
                  <Button variant="default" onClick={() => void assignees.refetch()}>
                    Load staff again
                  </Button>
                </Stack>
              </Alert>
            )}
            {assignees.data && members.length === 0 && (
              <Alert color="orange" role="alert">
                This warehouse has no active staff member.
              </Alert>
            )}
            {members.length > 0 && (
              <Select
                label="Assign to"
                placeholder="Choose a person"
                withAsterisk
                searchable
                nothingFoundMessage="Nobody found"
                data={members.map((m) => ({
                  value: m.id,
                  label: `${m.firstName} ${m.lastName} (${ROLE_LABELS[m.role]})${
                    m.id === task.assignee?.staffMemberId ? ' - current' : ''
                  }`,
                }))}
                {...form.getInputProps('assigneeStaffMemberId')}
                value={chosen?.id ?? null}
                onChange={(value) => form.setFieldValue('assigneeStaffMemberId', value ?? '')}
              />
            )}
            <Group justify="flex-end">
              <Button variant="default" disabled={assign.isPending} onClick={dialog.close}>
                Cancel
              </Button>
              <Button
                type="submit"
                disabled={!assignable || stale || !assignees.data}
                loading={form.submitting}
              >
                Confirm
              </Button>
            </Group>
          </Stack>
        </form>
      </Modal>
    </>
  );
}
