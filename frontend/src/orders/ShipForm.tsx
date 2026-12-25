import { Alert, Button, Group, Stack, Table, Text, TextInput, Title } from '@mantine/core';
import { useForm } from '@mantine/form';
import { useCallback, useEffect, useRef } from 'react';
import { Link } from 'react-router-dom';
import { formatAddress } from '../address/address';
import { UnsavedChangesGuard } from '../components/UnsavedChangesGuard';
import { keepEnter } from '../inbound/formHelpers';
import { CommandFooter } from './CommandFooter';
import { useShipOrder } from './packShipApi';
import { parcelText } from './parcelValues';
import classes from './ship.module.css';
import { STAFF_ORDERS_PATH, isShippable } from './staffAccess';
import type { ShipInput, StaffOrder } from './staffTypes';
import { useOrderCommand } from './useOrderCommand';
import { useWayBack } from './wayBack';

type ShipValues = Pick<ShipInput, 'carrier' | 'trackingNumber'>;

const FIELDS = ['carrier', 'trackingNumber'];
const MAX_LENGTH = 100;

const required = (message: string) => (value: string) => {
  const text = value.trim();
  if (!text) return message;
  // no `maxLength` on the input: it would cut off a scanned number without a word
  return text.length > MAX_LENGTH ? `At most ${MAX_LENGTH} characters` : null;
};

/** Why there is nothing to ship, and what was recorded if somebody (or this page) was first. */
function NotShippable({ order, entered }: { order: StaffOrder; entered: ShipValues }) {
  const detailPath = `${STAFF_ORDERS_PATH}/${order.id}`;
  const back = useWayBack(order.id);
  const { status, carrier, trackingNumber } = order;
  const text =
    status === 'CANCELLED'
      ? 'This order was cancelled. Do not hand the parcel to a carrier.'
      : status === 'SHIPPED'
        ? 'This order is already shipped.'
        : 'This order is not packed yet.';
  const differs =
    status === 'SHIPPED' &&
    ((entered.carrier.trim() !== '' && entered.carrier.trim() !== carrier) ||
      (entered.trackingNumber.trim() !== '' && entered.trackingNumber.trim() !== trackingNumber));
  return (
    <Alert color="blue" role="alert" title="Nothing to ship">
      <Stack gap="xs" align="flex-start">
        <span>{text}</span>
        {status === 'SHIPPED' && (
          <span className={classes.anywhere}>
            Recorded: carrier {carrier}, tracking number {trackingNumber}.
          </span>
        )}
        {differs && (
          <Text fw={700}>
            This is not what you entered here. Tell a warehouse manager if the parcel carries
            another number.
          </Text>
        )}
        <Group>
          <Button component={Link} to={detailPath}>
            Open the order
          </Button>
          {back.path !== detailPath && (
            <Button component={Link} to={back.path} variant="default">
              {back.label}
            </Button>
          )}
        </Group>
      </Stack>
    </Alert>
  );
}

/** What the parcel in the hand is compared with before it is handed over. */
function Parcel({ order }: { order: StaffOrder }) {
  const { recipient, parcel } = order;
  const rows: [string, string | undefined][] = [
    ['Recipient', recipient.name],
    ['Address', formatAddress(recipient.address)],
    ['Phone', recipient.phone],
    ['Parcel', parcel && parcelText(parcel)],
    ['External reference', order.externalOrderReference],
    ['Sales channel', order.salesChannel],
  ];
  return (
    <Table variant="vertical" withTableBorder aria-label="Parcel">
      <Table.Tbody>
        {rows
          .filter(([, value]) => value)
          .map(([name, value]) => (
            <Table.Tr key={name}>
              <Table.Th w={220}>{name}</Table.Th>
              <Table.Td className={classes.anywhere}>{value}</Table.Td>
            </Table.Tr>
          ))}
      </Table.Tbody>
    </Table>
  );
}

/** UC-FULFILLMENT-012. `order` is as last read: the version of a confirmation is taken from it. */
export function ShipForm({ order }: { order: StaffOrder }) {
  const back = useWayBack(order.id);
  const ship = useShipOrder(order.id);
  const form = useForm<ShipValues>({
    initialValues: { carrier: '', trackingNumber: '' },
    validate: {
      carrier: required('Enter the carrier'),
      trackingNumber: required('Enter the tracking number'),
    },
  });
  const command = useOrderCommand({
    form,
    fields: FIELDS,
    send: ship.mutateAsync,
    next: back.path,
    done: (shipped) => `${shipped.orderNumber} is shipped.`,
  });
  const open = isShippable(order);
  const locked = command.saving || command.unconfirmed;
  const carrierField = useRef<HTMLInputElement>(null);
  const trackingField = useRef<HTMLInputElement>(null);

  const { getValues } = form;
  const { isCompleted } = command;
  const hasChanges = useCallback(
    () => open && !isCompleted() && Object.values(getValues()).some((value) => value !== ''),
    [open, isCompleted, getValues],
  );

  // A scanner types wherever the focus is. Outside of the fields its characters would be lost and
  // its Enter would press the button that has the focus.
  useEffect(() => {
    const redirect = (event: globalThis.KeyboardEvent) => {
      const target = event.target as HTMLElement;
      if (event.key.length !== 1 || event.key === ' ') return;
      if (event.ctrlKey || event.metaKey || event.altKey) return;
      if (target.closest('input, textarea, select, [role="dialog"]')) return;
      trackingField.current?.focus();
      trackingField.current?.select();
    };
    document.addEventListener('keydown', redirect);
    return () => document.removeEventListener('keydown', redirect);
  }, []);

  if (!open && !command.saving) return <NotShippable order={order} entered={form.getValues()} />;

  const goTo = (field: HTMLInputElement | null) => {
    field?.focus();
    // the next scan replaces what is there instead of being appended to it
    field?.select();
  };

  return (
    <form
      noValidate
      onSubmit={(event) => {
        command.clearFailure();
        form.onSubmit(({ carrier, trackingNumber }) =>
          command.submit({
            version: order.version,
            carrier: carrier.trim(),
            trackingNumber: trackingNumber.trim(),
          }),
        )(event);
      }}
      // shipping cannot be undone: only the button confirms, never the Enter of a scanner
      onKeyDown={keepEnter}
    >
      <UnsavedChangesGuard hasChanges={hasChanges} saving={command.saving} />
      <Stack maw={960}>
        {order.type === 'RETURN_TO_SELLER' && (
          <Alert color="orange" title="Return to the seller">
            The recipient is the seller. Carrier and tracking number of a return cannot be corrected
            later: check them before you confirm.
          </Alert>
        )}
        <Parcel order={order} />

        <Title order={3}>Shipment</Title>
        <TextInput
          label="Carrier"
          autoComplete="off"
          withAsterisk
          maw={420}
          disabled={locked}
          ref={carrierField}
          {...form.getInputProps('carrier')}
          onKeyDown={(event) => {
            if (event.key !== 'Enter' || !form.getValues().carrier.trim()) return;
            // not selected: a number that is already there must not be replaced by the next key
            const tracking = trackingField.current;
            tracking?.focus();
            tracking?.setSelectionRange(tracking.value.length, tracking.value.length);
          }}
        />
        <TextInput
          label="Tracking number"
          description="Type it or scan it from the label"
          autoComplete="off"
          autoCapitalize="off"
          spellCheck={false}
          withAsterisk
          // a scan right after opening the page belongs here, not into the carrier
          autoFocus
          maw={420}
          disabled={locked}
          ref={trackingField}
          {...form.getInputProps('trackingNumber')}
          onKeyDown={(event) => {
            const { carrier, trackingNumber } = form.getValues();
            if (event.key !== 'Enter' || !trackingNumber.trim()) return;
            if (carrier.trim()) {
              goTo(trackingField.current);
            } else {
              form.setFieldError('carrier', 'Enter the carrier');
              goTo(carrierField.current);
            }
          }}
        />

        <Text>Shipping cannot be undone. Check the carrier and the tracking number.</Text>
        <CommandFooter
          command={command}
          what="shipment"
          submitLabel="Confirm shipment"
          back={back}
        />
      </Stack>
    </form>
  );
}
