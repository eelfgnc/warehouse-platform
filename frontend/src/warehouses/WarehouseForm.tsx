import { Alert, Button, Group, SimpleGrid, Stack, TextInput } from '@mantine/core';
import { useForm } from '@mantine/form';
import { useMemo, useState, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import {
  ADDRESS_FIELDS,
  addressValidation,
  required,
  toAddress,
  toAddressValues,
} from '../address/address';
import { AddressFields } from '../address/AddressFields';
import { ApiError } from '../api/problem';
import { applyProblemToForm } from '../api/problemForm';
import { errorMessage } from '../api/problemMessages';
import { StableSelect } from '../components/StableSelect';
import type { Warehouse, WarehouseInput } from './api';

const FIELDS = ['code', 'name', 'timeZone', 'dayStartTime', ...ADDRESS_FIELDS];
const CODE = /^[A-Z0-9][A-Z0-9_-]{0,31}$/;

interface WarehouseFormProps {
  /** The warehouse to edit; undefined creates a new one. */
  warehouse?: Warehouse;
  submitLabel: string;
  cancelTo: string;
  /** Rejects with the API error; the form shows it. */
  onSubmit: (input: WarehouseInput) => Promise<void>;
  /** Shown next to the message when the warehouse was changed by someone else. */
  conflictAction?: ReactNode;
}

/** UC-WAREHOUSE-001, UC-WAREHOUSE-003 */
export function WarehouseForm({
  warehouse,
  submitLabel,
  cancelTo,
  onSubmit,
  conflictAction,
}: WarehouseFormProps) {
  const [formErrors, setFormErrors] = useState<string[]>([]);
  const [conflict, setConflict] = useState(false);
  const zones = useMemo(() => timeZones(warehouse?.timeZone), [warehouse?.timeZone]);
  const form = useForm({
    initialValues: {
      code: warehouse?.code ?? '',
      name: warehouse?.name ?? '',
      timeZone: (warehouse?.timeZone ?? null) as string | null,
      dayStartTime: warehouse?.dayStartTime ?? '06:00',
      address: toAddressValues(warehouse?.address),
    },
    validate: {
      code: (v) =>
        CODE.test(v.trim().toUpperCase())
          ? null
          : 'Use 1 to 32 letters, digits, - or _, starting with a letter or digit',
      name: required('the name', 200),
      timeZone: (v) => (v ? null : 'Select a time zone'),
      dayStartTime: (v) => (v ? null : 'Enter a time'),
      address: addressValidation,
    },
  });

  const submit = form.onSubmit(async (values) => {
    setFormErrors([]);
    setConflict(false);
    try {
      await onSubmit({
        code: values.code.trim().toUpperCase(),
        name: values.name.trim(),
        timeZone: values.timeZone ?? '',
        dayStartTime: values.dayStartTime,
        address: toAddress(values.address),
      });
    } catch (error) {
      const code = error instanceof ApiError ? error.problem?.code : undefined;
      if (code === 'DUPLICATE_WAREHOUSE_CODE') {
        form.setErrors({ code: errorMessage(error) });
      } else {
        setConflict(code === 'CONCURRENT_MODIFICATION');
        setFormErrors(applyProblemToForm(form, error, FIELDS));
      }
    }
  });

  return (
    <form onSubmit={submit} noValidate>
      <Stack maw={720}>
        {formErrors.length > 0 && (
          <Alert color="red" role="alert" title="The warehouse was not saved">
            <Stack gap="xs" align="flex-start">
              {formErrors.map((message) => (
                <span key={message}>{message}</span>
              ))}
              {conflict && conflictAction}
            </Stack>
          </Alert>
        )}
        <TextInput
          label="Code"
          description={
            warehouse
              ? 'The code cannot be changed.'
              : 'Short and unique, for example WH1. It cannot be changed later.'
          }
          withAsterisk
          disabled={warehouse !== undefined}
          {...form.getInputProps('code')}
        />
        <TextInput label="Name" withAsterisk {...form.getInputProps('name')} />
        <AddressFields inputProps={form.getInputProps} />
        <SimpleGrid cols={{ base: 1, sm: 2 }}>
          <StableSelect
            label="Time zone"
            withAsterisk
            searchable
            data={zones}
            {...form.getInputProps('timeZone')}
          />
          <TextInput
            type="time"
            label="Start of day"
            description="Local time at which the tasks of the day are assigned"
            withAsterisk
            {...form.getInputProps('dayStartTime')}
          />
        </SimpleGrid>
        <Group>
          <Button type="submit" loading={form.submitting}>
            {submitLabel}
          </Button>
          <Button component={Link} to={cancelTo} variant="default">
            Cancel
          </Button>
        </Group>
      </Stack>
    </form>
  );
}

/** Browsers leave out UTC and may know a stored zone under another name. */
function timeZones(current?: string): string[] {
  return [
    ...new Set([...(current ? [current] : []), ...Intl.supportedValuesOf('timeZone'), 'UTC']),
  ];
}
