import { Alert, Button, Group, Modal, Stack, Text } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { useEffect, useRef } from 'react';
import { isUnconfirmed } from '../api/outcome';
import { ApiError } from '../api/problem';
import { errorMessage } from '../api/problemMessages';
import { formatDate } from '../inbound/labels';
import { useRemoveAbsence, type Absence } from './absenceApi';

interface RemoveAbsenceDialogProps {
  staffMemberId: string;
  name: string;
  absence: Absence;
  onClose: () => void;
}

const isPast = (error: unknown) =>
  error instanceof ApiError &&
  (error.problem?.errors?.some((e) => e.code === 'PAST_ABSENCE') ?? false);

/** UC-WAREHOUSE-020. Mounted while open. */
export function RemoveAbsenceDialog({
  staffMemberId,
  name,
  absence,
  onClose,
}: RemoveAbsenceDialogProps) {
  const remove = useRemoveAbsence(staffMemberId);
  const inFlight = useRef(false);
  const mounted = useRef(false);
  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
    };
  }, []);
  const period = `${formatDate(absence.fromDate)} to ${formatDate(absence.toDate)}`;
  const { error } = remove;
  const past = isPast(error);
  const gone = error instanceof ApiError && error.httpStatus === 404;

  const confirm = async () => {
    if (inFlight.current) return;
    inFlight.current = true;
    try {
      await remove.mutateAsync(absence.id);
      notifications.show({ message: `Absence removed: ${period}.` });
      if (mounted.current) onClose();
    } catch (failure) {
      // otherwise the open dialog shows it
      if (!mounted.current) {
        notifications.show({
          color: 'red',
          autoClose: false,
          message: `The absence of ${name} (${period}) may not have been removed. Check their absences. ${errorMessage(failure)}`,
        });
      }
    } finally {
      inFlight.current = false;
    }
  };

  return (
    <Modal
      opened
      onClose={() => {
        if (!remove.isPending) onClose();
      }}
      title="Remove absence"
    >
      <Stack>
        {error && (
          <Alert
            color={gone ? 'blue' : 'red'}
            role="alert"
            title={
              // an earlier attempt with a lost answer may be the one that removed it
              gone
                ? 'Nothing to remove'
                : isUnconfirmed(error)
                  ? 'We could not confirm that the absence was removed'
                  : 'The absence was not removed'
            }
          >
            {past
              ? 'This absence is already past in every warehouse of this person. It stays as a record and cannot be removed.'
              : gone
                ? 'There is nothing to remove: the absence no longer exists, or this person is no longer in your warehouses.'
                : errorMessage(error)}
            {isUnconfirmed(error) && ' You can safely try again.'}
          </Alert>
        )}
        <Text>
          Remove the absence of {name} from {period}?
        </Text>
        <Text>
          This person counts as available on those days again, and tasks that wait without a worker
          are tried again. Tasks that already moved to someone else do not come back.
        </Text>
        <Group justify="flex-end">
          <Button variant="default" disabled={remove.isPending} onClick={onClose}>
            Close
          </Button>
          <Button
            color="red"
            disabled={past || gone}
            loading={remove.isPending}
            onClick={() => void confirm()}
          >
            Remove absence
          </Button>
        </Group>
      </Stack>
    </Modal>
  );
}
