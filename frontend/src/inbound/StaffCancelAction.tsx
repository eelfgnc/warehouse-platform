import { Alert, Button, Group, Modal, Radio, Stack, Text, Textarea } from '@mantine/core';
import { useForm } from '@mantine/form';
import { notifications } from '@mantine/notifications';
import { useState } from 'react';
import { applyProblemToForm } from '../api/problemForm';
import { STAFF_CANCEL_REASONS } from './labels';
import { codeOf, isUnconfirmed } from '../api/outcome';
import { CHANGED_MESSAGE, STALE_MESSAGE } from './outcome';
import { useStaffCancelShipment } from './staffApi';
import type { CancelReasonCode, StaffShipment } from './types';
import { useActionDialog } from './useActionDialog';

const MAX_NOTE = 1000;

/**
 * UC-INBOUND-005: cancels a submitted shipment that will not arrive. Stays mounted in every status:
 * an open dialog must survive a change of the status.
 */
export function StaffCancelAction({ shipment }: { shipment: StaffShipment }) {
  const dialog = useActionDialog(shipment);
  const cancel = useStaffCancelShipment(shipment.id);
  const [errors, setErrors] = useState<string[]>([]);
  const [unconfirmed, setUnconfirmed] = useState(false);
  const form = useForm<{ reasonCode: CancelReasonCode | ''; note: string }>({
    initialValues: { reasonCode: '', note: '' },
    validate: {
      reasonCode: (value) => (value ? null : 'Select a reason'),
      note: (value) => (value.trim().length > MAX_NOTE ? `At most ${MAX_NOTE} characters` : null),
    },
  });
  const stale = dialog.stale && !cancel.isSuccess && !cancel.isPending;
  // the failed attempt, or someone else, has done it after all
  const done = cancel.isError && shipment.status === 'CANCELLED';

  const confirm = form.onSubmit(async ({ reasonCode, note }) => {
    if (!reasonCode) return;
    setErrors([]);
    try {
      const saved = await cancel.mutateAsync({
        version: dialog.seen.version,
        reasonCode,
        note: note.trim() || undefined,
      });
      dialog.close();
      form.reset();
      notifications.show({ message: `${saved.shipmentNumber} was cancelled.` });
    } catch (error) {
      setUnconfirmed(isUnconfirmed(error));
      const messages = applyProblemToForm(form, error, ['reasonCode', 'note']);
      setErrors(codeOf(error) === 'CONCURRENT_MODIFICATION' ? [CHANGED_MESSAGE] : messages);
    }
  });

  return (
    <>
      {shipment.status === 'SUBMITTED' && (
        <Button
          color="red"
          variant="outline"
          onClick={() => {
            // what was typed is kept: the dialog is also reopened after a conflict
            form.clearErrors();
            cancel.reset();
            setErrors([]);
            dialog.open();
          }}
        >
          Cancel shipment
        </Button>
      )}
      <Modal
        opened={dialog.opened}
        onClose={() => {
          if (!cancel.isPending) dialog.close();
        }}
        title={`Cancel ${shipment.shipmentNumber}`}
        closeButtonProps={{ size: 'xl', 'aria-label': 'Close dialog' }}
      >
        <form onSubmit={confirm} noValidate>
          <Stack>
            {done && (
              <Alert color="blue" role="alert">
                This shipment is cancelled. There is nothing left to do.
              </Alert>
            )}
            {!done && errors.length > 0 && (
              <Alert
                color="red"
                role="alert"
                title={
                  unconfirmed
                    ? 'We could not confirm that the shipment was cancelled'
                    : 'The shipment was not cancelled'
                }
              >
                <Stack gap="xs">
                  {errors.map((message) => (
                    <span key={message}>{message}</span>
                  ))}
                  {unconfirmed && <span>Check the shipment before you try again.</span>}
                </Stack>
              </Alert>
            )}
            {!done && stale && (
              <Alert color="blue" role="alert">
                {STALE_MESSAGE}
              </Alert>
            )}
            <Text>
              Cancel a shipment that will not arrive. It cannot be restored or received afterwards.
            </Text>
            <Radio.Group
              label="Reason"
              description="The seller sees this reason"
              withAsterisk
              {...form.getInputProps('reasonCode')}
            >
              <Stack gap={0}>
                {Object.entries(STAFF_CANCEL_REASONS).map(([value, label]) => (
                  <Radio key={value} value={value} label={label} />
                ))}
              </Stack>
            </Radio.Group>
            <Textarea
              label="Staff note"
              description={`Optional, at most ${MAX_NOTE} characters. The seller never sees it.`}
              autosize
              minRows={3}
              {...form.getInputProps('note')}
            />
            <Group justify="flex-end">
              <Button variant="default" disabled={cancel.isPending} onClick={dialog.close}>
                Keep shipment
              </Button>
              <Button type="submit" color="red" disabled={done || stale} loading={form.submitting}>
                Confirm cancellation
              </Button>
            </Group>
          </Stack>
        </form>
      </Modal>
    </>
  );
}
