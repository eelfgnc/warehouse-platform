import { Alert, Button, Group, Modal, Stack, Text, Textarea } from '@mantine/core';
import { useForm } from '@mantine/form';
import { useDisclosure } from '@mantine/hooks';
import { notifications } from '@mantine/notifications';
import { useState } from 'react';
import { Link } from 'react-router-dom';
import { applyProblemToForm, mapProblemErrors } from '../api/problemForm';
import { useCancelShipment, useSubmitShipment } from './api';
import { FIELDS } from './formValues';
import { CHANGED_MESSAGE, codeOf, isUnconfirmed } from './outcome';
import type { Shipment } from './types';

const MAX_REASON = 1000;
const STALE =
  'This shipment was changed in the meantime. Close this dialog and check it before you try again.';

interface ActionProps {
  shipment: Shipment;
}

/**
 * The commands of a seller on one shipment. A draft can be edited, submitted and cancelled, a
 * submitted shipment only cancelled (UC-INBOUND-002 to 004).
 */
export function ShipmentActions({
  shipment,
  basePath,
  onSubmitting,
}: ActionProps & { basePath: string; onSubmitting: (seen: Shipment) => void }) {
  const draft = shipment.status === 'DRAFT';
  return (
    <>
      {draft && (
        <Button component={Link} to={`${basePath}/${shipment.id}/edit`} variant="default">
          Edit
        </Button>
      )}
      {/* the dialogs stay mounted: an open one must survive a change of the status */}
      <SubmitAction shipment={shipment} offered={draft} onSubmitting={onSubmitting} />
      <CancelAction shipment={shipment} offered={draft || shipment.status === 'SUBMITTED'} />
    </>
  );
}

/** What the dialog was opened for; a command always carries the version the seller has seen. */
function useActionDialog(shipment: Shipment) {
  const [seen, setSeen] = useState(shipment);
  const [opened, { open, close }] = useDisclosure();
  return {
    opened,
    close,
    seen,
    stale: shipment.version !== seen.version,
    open: () => {
      setSeen(shipment);
      open();
    },
  };
}

/** Readable names for the field errors of a submit, which has no form of its own. */
function submitErrors(error: unknown, shipment: Shipment): string[] {
  const { fieldErrors, unmapped } = mapProblemErrors(error, FIELDS);
  const label = (path: string) => {
    const [list, index] = path.split('.');
    if (list === 'expectedArrivalDate') return 'Expected arrival date';
    if (index === undefined) return list === 'lines' ? 'Products' : 'Packages';
    const number = Number(index) + 1;
    if (list === 'packages') return `Package ${number}`;
    const sku = shipment.lines[Number(index)]?.sku;
    return sku ? `Line ${number} (${sku})` : `Line ${number}`;
  };
  return [
    ...(codeOf(error) === 'CONCURRENT_MODIFICATION' ? [CHANGED_MESSAGE] : unmapped),
    ...Object.entries(fieldErrors).map(([path, message]) => `${label(path)}: ${message}`),
  ];
}

function SubmitAction({
  shipment,
  offered,
  onSubmitting,
}: ActionProps & { offered: boolean; onSubmitting: (seen: Shipment) => void }) {
  const dialog = useActionDialog(shipment);
  const submit = useSubmitShipment(shipment.id);
  const stale = dialog.stale && !submit.isSuccess && !submit.isPending;
  // the failed attempt, or someone else, has done it after all
  const done = submit.isError && shipment.status === 'SUBMITTED';

  const confirm = () => {
    onSubmitting(dialog.seen);
    submit.mutate(dialog.seen.version, {
      onSuccess: (saved) => {
        dialog.close();
        notifications.show({ message: `${saved.shipmentNumber} was submitted.` });
      },
    });
  };

  return (
    <>
      {offered && (
        <Button
          onClick={() => {
            submit.reset();
            dialog.open();
          }}
        >
          Submit
        </Button>
      )}
      <Modal
        opened={dialog.opened}
        onClose={() => {
          if (!submit.isPending) dialog.close();
        }}
        title="Submit shipment"
      >
        <Stack>
          {done && (
            <Alert color="blue" role="alert">
              This shipment is submitted. There is nothing left to do.
            </Alert>
          )}
          {!done && submit.error && (
            <Alert
              color="red"
              role="alert"
              title={
                isUnconfirmed(submit.error)
                  ? 'We could not confirm that the shipment was submitted'
                  : 'The shipment was not submitted'
              }
            >
              <Stack gap="xs">
                {submitErrors(submit.error, dialog.seen).map((message) => (
                  <span key={message}>{message}</span>
                ))}
                {isUnconfirmed(submit.error) && (
                  <span>Check the shipment before you try again.</span>
                )}
              </Stack>
            </Alert>
          )}
          {!done && stale && (
            <Alert color="blue" role="alert">
              {STALE}
            </Alert>
          )}
          <Text>
            Submit when the goods are on their way. After that the products and packages can no
            longer be changed.
          </Text>
          <Group justify="flex-end">
            <Button variant="default" disabled={submit.isPending} onClick={dialog.close}>
              Close
            </Button>
            <Button disabled={stale} loading={submit.isPending} onClick={confirm}>
              Submit shipment
            </Button>
          </Group>
        </Stack>
      </Modal>
    </>
  );
}

function CancelAction({ shipment, offered }: ActionProps & { offered: boolean }) {
  const dialog = useActionDialog(shipment);
  const cancel = useCancelShipment(shipment.id);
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
  const done = cancel.isError && shipment.status === 'CANCELLED';

  const confirm = form.onSubmit(async ({ reason }) => {
    setErrors([]);
    try {
      const saved = await cancel.mutateAsync({
        version: dialog.seen.version,
        reason: reason.trim() || undefined,
      });
      dialog.close();
      form.reset();
      notifications.show({ message: `${saved.shipmentNumber} was cancelled.` });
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
          Cancel shipment
        </Button>
      )}
      <Modal
        opened={dialog.opened}
        onClose={() => {
          if (!cancel.isPending) dialog.close();
        }}
        title={`Cancel ${shipment.shipmentNumber}`}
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
                {STALE}
              </Alert>
            )}
            <Text>A cancelled shipment cannot be restored. It stays in your list.</Text>
            <Textarea
              label="Reason"
              description={`Optional, at most ${MAX_REASON} characters`}
              autosize
              minRows={3}
              {...form.getInputProps('reason')}
            />
            <Group justify="flex-end">
              <Button variant="default" disabled={cancel.isPending} onClick={dialog.close}>
                Keep shipment
              </Button>
              <Button type="submit" color="red" disabled={stale} loading={form.submitting}>
                Confirm cancellation
              </Button>
            </Group>
          </Stack>
        </form>
      </Modal>
    </>
  );
}
