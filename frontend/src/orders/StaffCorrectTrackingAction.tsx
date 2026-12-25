import { Alert, Button, Group, Modal, Stack, Text, TextInput } from '@mantine/core';
import { useForm } from '@mantine/form';
import { useDisclosure } from '@mantine/hooks';
import { notifications } from '@mantine/notifications';
import { useState } from 'react';
import { codeOf, isUnconfirmed } from '../api/outcome';
import { applyProblemToForm } from '../api/problemForm';
import { CHANGED_MESSAGE } from './outcome';
import { useCanCorrectTracking } from './staffAccess';
import { useCorrectTracking } from './staffApi';
import type { StaffOrder } from './staffTypes';

const MAX_LENGTH = 100;
const FIELDS = ['carrier', 'trackingNumber'] as const;

type Values = Record<(typeof FIELDS)[number], string>;

const stored = (order: StaffOrder): Values => ({
  carrier: order.carrier ?? '',
  trackingNumber: order.trackingNumber ?? '',
});

const check = (name: string) => (value: string) => {
  const length = value.trim().length;
  if (length === 0) return `Enter the ${name}`;
  return length > MAX_LENGTH ? `At most ${MAX_LENGTH} characters` : null;
};

/**
 * UC-FULFILLMENT-014, manager and admin. Stays mounted in every status, like the cancel dialog: an
 * open dialog must survive a change of the order.
 */
export function StaffCorrectTrackingAction({ order }: { order: StaffOrder }) {
  const offered = useCanCorrectTracking(order);
  const [opened, { open, close }] = useDisclosure();
  const save = useCorrectTracking(order.id);
  // the stored values and version the form was last brought up to
  const [base, setBase] = useState(() => ({ ...stored(order), version: order.version }));
  const [errors, setErrors] = useState<string[]>([]);
  const [unconfirmed, setUnconfirmed] = useState(false);
  const form = useForm<Values>({
    initialValues: stored(order),
    validate: { carrier: check('carrier'), trackingNumber: check('tracking number') },
  });
  const current = stored(order);
  const stale = order.version !== base.version && !save.isPending;
  // the failed attempt, or someone else, has stored exactly these values since
  const done =
    save.isError &&
    order.version !== save.variables.version &&
    FIELDS.every((field) => current[field] === save.variables[field]);

  /** A field the user did not change follows the stored value; typed text is kept. */
  const catchUp = () => {
    const values = form.getValues();
    for (const field of FIELDS) {
      if (values[field] === base[field]) form.setFieldValue(field, current[field]);
    }
    setBase({ ...current, version: order.version });
    setErrors([]);
    save.reset();
  };

  const confirm = form.onSubmit(async (values) => {
    setErrors([]);
    try {
      const saved = await save.mutateAsync({
        version: base.version,
        carrier: values.carrier.trim(),
        trackingNumber: values.trackingNumber.trim(),
      });
      close();
      form.setValues(stored(saved));
      setBase({ ...stored(saved), version: saved.version });
      notifications.show({
        message:
          saved.version === base.version
            ? `Nothing to change: these values are already stored for ${saved.orderNumber}.`
            : `Tracking of ${saved.orderNumber} was corrected.`,
      });
    } catch (error) {
      setUnconfirmed(isUnconfirmed(error));
      const messages = applyProblemToForm(form, error, FIELDS);
      setErrors(codeOf(error) === 'CONCURRENT_MODIFICATION' ? [CHANGED_MESSAGE] : messages);
    }
  });

  return (
    <>
      {offered && (
        <Button
          variant="outline"
          onClick={() => {
            form.clearErrors();
            catchUp();
            open();
          }}
        >
          Correct tracking
        </Button>
      )}
      <Modal
        opened={opened}
        onClose={() => {
          if (!save.isPending) close();
        }}
        title={`Correct tracking of ${order.orderNumber}`}
        closeButtonProps={{ size: 'xl', 'aria-label': 'Close dialog' }}
      >
        <form onSubmit={confirm} noValidate>
          <Stack>
            {done && (
              <Alert color="blue" role="alert">
                The order now holds the values you entered. There is nothing left to do.
              </Alert>
            )}
            {!done && !stale && errors.length > 0 && (
              <Alert
                color="red"
                role="alert"
                title={
                  unconfirmed
                    ? 'We could not confirm that the correction was saved'
                    : 'The correction was not saved'
                }
              >
                <Stack gap="xs">
                  {errors.map((message) => (
                    <span key={message}>{message}</span>
                  ))}
                  {unconfirmed && <span>Check the stored values before you try again.</span>}
                </Stack>
              </Alert>
            )}
            {!done && stale && (
              <Alert color="orange" role="alert" title="This order was changed in the meantime">
                <Stack gap="xs" align="flex-start">
                  <span>
                    Compare the values stored now with yours. What you typed is kept; the other
                    fields take the stored values.
                  </span>
                  <Button variant="default" onClick={catchUp}>
                    Continue with the stored values
                  </Button>
                </Stack>
              </Alert>
            )}
            <Text style={{ overflowWrap: 'anywhere' }}>
              Stored now: carrier <b>{current.carrier}</b>, tracking number{' '}
              <b>{current.trackingNumber}</b>
            </Text>
            <Text>
              The seller is not notified of a correction. They see the new values in the order.
            </Text>
            <TextInput label="Carrier" withAsterisk {...form.getInputProps('carrier')} />
            <TextInput
              label="Tracking number"
              withAsterisk
              {...form.getInputProps('trackingNumber')}
            />
            <Group justify="flex-end">
              <Button variant="default" disabled={save.isPending} onClick={close}>
                {done ? 'Close' : 'Cancel'}
              </Button>
              <Button type="submit" disabled={done || stale || !offered} loading={form.submitting}>
                Save correction
              </Button>
            </Group>
          </Stack>
        </form>
      </Modal>
    </>
  );
}
