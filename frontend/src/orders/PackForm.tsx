import { Alert, Button, Group, Radio, Stack, Table, Text, TextInput, Title } from '@mantine/core';
import { useForm } from '@mantine/form';
import { useCallback, useState } from 'react';
import { Link } from 'react-router-dom';
import { AttachmentUploader } from '../attachments/AttachmentUploader';
import { refusedFiles } from '../attachments/errors';
import { useAttachmentUploads } from '../attachments/useAttachmentUploads';
import { UnsavedChangesGuard } from '../components/UnsavedChangesGuard';
import { keepEnter } from '../inbound/formHelpers';
import { CommandFooter } from './CommandFooter';
import { usePackOrder } from './packShipApi';
import {
  differsFrom,
  emptyParcel,
  measureHint,
  PARCEL_FIELDS,
  parcelText,
  parcelValidation,
  toPackInput,
  unitOf,
  type ParcelValues,
} from './parcelValues';
import { STAFF_ORDERS_PATH, isPackable } from './staffAccess';
import type { PackInput, StaffOrder } from './staffTypes';
import { useOrderCommand } from './useOrderCommand';
import { useWayBack } from './wayBack';

const LABELS = {
  weightGrams: 'Weight',
  lengthMm: 'Length',
  widthMm: 'Width',
  heightMm: 'Height',
} as const;

/** Why there is nothing to pack, and what was recorded if somebody (or this page) was first. */
function NotPackable({ order, entered }: { order: StaffOrder; entered: ParcelValues }) {
  const detailPath = `${STAFF_ORDERS_PATH}/${order.id}`;
  const back = useWayBack(order.id);
  const { parcel, status } = order;
  const text =
    status === 'CANCELLED'
      ? 'This order was cancelled. Do not pack it.'
      : status === 'PACKED' || status === 'SHIPPED'
        ? 'This order is already packed.'
        : 'This order is not picked yet.';
  return (
    <Alert color="blue" role="alert" title="Nothing to pack">
      <Stack gap="xs" align="flex-start">
        <span>{text}</span>
        {parcel && <span>Recorded parcel: {parcelText(parcel)}.</span>}
        {parcel && differsFrom(entered, parcel) && (
          <Text fw={700}>This is not what you entered here. Check the parcel.</Text>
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

function Contents({ order }: { order: StaffOrder }) {
  return (
    <Table.ScrollContainer minWidth={480}>
      <Table aria-label="Contents of the parcel" withTableBorder>
        <Table.Thead>
          <Table.Tr>
            <Table.Th>SKU</Table.Th>
            <Table.Th>Product</Table.Th>
            <Table.Th>Quantity</Table.Th>
          </Table.Tr>
        </Table.Thead>
        <Table.Tbody>
          {order.lines.map((line) => (
            <Table.Tr key={line.lineId}>
              <Table.Td>{line.sku}</Table.Td>
              <Table.Td>{line.productName}</Table.Td>
              <Table.Td>{line.quantity.toLocaleString('en-US')}</Table.Td>
            </Table.Tr>
          ))}
        </Table.Tbody>
      </Table>
    </Table.ScrollContainer>
  );
}

/** UC-FULFILLMENT-011. `order` is as last read: the version of a confirmation is taken from it. */
export function PackForm({ order }: { order: StaffOrder }) {
  const back = useWayBack(order.id);
  const pack = usePackOrder(order.id);
  const form = useForm<ParcelValues>({
    initialValues: emptyParcel(),
    validate: parcelValidation,
  });
  const photos = useAttachmentUploads({ sellerId: order.sellerId });
  // once a confirmation was tried, what still stands in the way of it is shown
  const [tried, setTried] = useState(false);
  const command = useOrderCommand({
    form,
    // the files show at their own tiles that they were refused
    fields: [...PARCEL_FIELDS, 'attachmentIds.*'],
    onFailure: (error, input: PackInput, unconfirmed) => {
      if (unconfirmed) photos.keep(input.attachmentIds ?? []);
      else photos.markInvalid(refusedFiles(error, () => input.attachmentIds));
    },
    send: pack.mutateAsync,
    next: back.path,
    done: (packed) => `${packed.orderNumber} is packed.`,
  });
  const open = isPackable(order);
  const locked = command.saving || command.unconfirmed;
  const values = form.getValues();

  const { getValues } = form;
  const { isCompleted } = command;
  const { hasFiles } = photos;
  const hasChanges = useCallback(
    () =>
      open &&
      !isCompleted() &&
      (hasFiles() || PARCEL_FIELDS.some((field) => getValues()[field] !== '')),
    [open, isCompleted, getValues, hasFiles],
  );

  if (!open && !command.saving) return <NotPackable order={order} entered={values} />;

  const unitChoice = (name: 'weightUnit' | 'lengthUnit', label: string, units: string[]) => (
    <Radio.Group
      label={label}
      {...form.getInputProps(name)}
      onChange={(unit) => {
        form.setFieldValue(name, unit as ParcelValues[typeof name]);
        for (const field of PARCEL_FIELDS) form.clearFieldError(field);
      }}
    >
      <Group>
        {units.map((unit) => (
          <Radio key={unit} value={unit} label={unit} disabled={locked} />
        ))}
      </Group>
    </Radio.Group>
  );

  const measure = (field: (typeof PARCEL_FIELDS)[number]) => (
    <TextInput
      label={`${LABELS[field]} (${unitOf(values, field)})`}
      description={measureHint(values, field)}
      inputMode="decimal"
      autoComplete="off"
      withAsterisk
      w={200}
      autoFocus={field === 'weightGrams'}
      disabled={locked}
      {...form.getInputProps(field)}
    />
  );

  return (
    <form
      noValidate
      onSubmit={(event) => {
        command.clearFailure();
        setTried(true);
        form.onSubmit((entered) => {
          if (photos.problem()) return;
          command.submit(toPackInput(entered, order.version, photos.ids('parcel')));
        })(event);
      }}
      // a scale or scanner that sends Enter must not record the packing
      onKeyDown={keepEnter}
    >
      <UnsavedChangesGuard hasChanges={hasChanges} saving={command.saving} subject="this packing" />
      <Stack maw={960}>
        <Title order={3}>Contents</Title>
        <Contents order={order} />

        <Title order={3}>Parcel</Title>
        {unitChoice('weightUnit', 'Weight unit', ['kg', 'g'])}
        <Group align="flex-start">{measure('weightGrams')}</Group>
        {unitChoice('lengthUnit', 'Size unit', ['cm', 'mm'])}
        <Group align="flex-start">
          {measure('lengthMm')}
          {measure('widthMm')}
          {measure('heightMm')}
        </Group>
        <AttachmentUploader
          uploads={photos}
          group="parcel"
          label="Packing photos"
          disabled={locked}
          error={tried ? photos.problem() : undefined}
        />

        <CommandFooter command={command} what="packing" submitLabel="Confirm packing" back={back} />
      </Stack>
    </form>
  );
}
