import { Alert, Button, Group, Modal, Stack, Text, Textarea } from '@mantine/core';
import { useForm } from '@mantine/form';
import { notifications } from '@mantine/notifications';
import { useState } from 'react';
import { applyProblemToForm } from '../api/problemForm';
import { codeOf, isUnconfirmed } from '../inbound/outcome';
import { useActionDialog } from '../inbound/useActionDialog';
import { useCancelOrder } from './api';
import { CHANGED_MESSAGE, STALE_MESSAGE } from './outcome';
import type { Order, OrderStatus } from './types';

const MAX_REASON = 1000;
/** UC-FULFILLMENT-003 BR-2: a seller may cancel until picking has started. */
const CANCELLABLE: readonly OrderStatus[] = [
  'AWAITING_RESERVATION',
  'ON_HOLD',
  'READY_FOR_PICKING',
];

export function CancelOrderAction({ order }: { order: Order }) {
  const offered = order.type === 'STANDARD' && CANCELLABLE.includes(order.status);
  const dialog = useActionDialog(order);
  const cancel = useCancelOrder(order.id);
  const [errors, setErrors] = useState<string[]>([]);
  const [unconfirmed, setUnconfirmed] = useState(false);
  const form = useForm({
    initialValues: { reason: '' },
    validate: {
      reason: (value) =>
        value.trim().length > MAX_REASON ? `At most ${MAX_REASON} characters` : null,
    },
  });
  const stale = dialog.stale && !cancel.isSuccess && !cancel.isPending;
  // the failed attempt, or someone else, has done it after all
  const done = cancel.isError && order.status === 'CANCELLED';

  const confirm = form.onSubmit(async ({ reason }) => {
    setErrors([]);
    try {
      const saved = await cancel.mutateAsync({
        version: dialog.seen.version,
        reason: reason.trim() || undefined,
      });
      dialog.close();
      form.reset();
      notifications.show({ message: `${saved.orderNumber} was cancelled.` });
    } catch (error) {
      setUnconfirmed(isUnconfirmed(error));
      const messages = applyProblemToForm(form, error, ['reason']);
      setErrors(codeOf(error) === 'CONCURRENT_MODIFICATION' ? [CHANGED_MESSAGE] : messages);
    }
  });

  return (
    <>
      {offered && (
        <Button
          color="red"
          variant="outline"
          onClick={() => {
            // the typed reason is kept: the dialog is also reopened after a conflict
            form.clearErrors();
            cancel.reset();
            setErrors([]);
            dialog.open();
          }}
        >
          Cancel order
        </Button>
      )}
      {/* stays mounted: an open dialog must survive a change of the status */}
      <Modal
        opened={dialog.opened}
        onClose={() => {
          if (!cancel.isPending) dialog.close();
        }}
        title={`Cancel ${order.orderNumber}`}
      >
        <form onSubmit={confirm} noValidate>
          <Stack>
            {done && (
              <Alert color="blue" role="alert">
                This order is cancelled. There is nothing left to do.
              </Alert>
            )}
            {!done && errors.length > 0 && (
              <Alert
                color="red"
                role="alert"
                title={
                  unconfirmed
                    ? 'We could not confirm that the order was cancelled'
                    : 'The order was not cancelled'
                }
              >
                <Stack gap="xs">
                  {errors.map((message) => (
                    <span key={message}>{message}</span>
                  ))}
                  {unconfirmed && <span>Check the order before you try again.</span>}
                </Stack>
              </Alert>
            )}
            {!done && stale && (
              <Alert color="blue" role="alert">
                {STALE_MESSAGE}
              </Alert>
            )}
            <Text>A cancelled order cannot be restored. It stays in your list.</Text>
            <Textarea
              label="Reason"
              description={`Optional, at most ${MAX_REASON} characters`}
              autosize
              minRows={3}
              {...form.getInputProps('reason')}
            />
            <Group justify="flex-end">
              <Button variant="default" disabled={cancel.isPending} onClick={dialog.close}>
                Keep order
              </Button>
              <Button
                type="submit"
                color="red"
                disabled={stale || !offered}
                loading={form.submitting}
              >
                Confirm cancellation
              </Button>
            </Group>
          </Stack>
        </form>
      </Modal>
    </>
  );
}
