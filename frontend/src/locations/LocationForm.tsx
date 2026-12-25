import { Alert, Button, Fieldset, Group, Select, Stack, TextInput } from '@mantine/core';
import { useForm } from '@mantine/form';
import { notifications } from '@mantine/notifications';
import { useEffect, useRef, useState, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import { applyProblemToForm } from '../api/problemForm';
import { errorMessage } from '../api/problemMessages';
import { TYPE_OPTIONS } from './labels';
import { codeOf, isUnconfirmed } from '../api/outcome';
import { CHANGED_MESSAGE, NOT_EMPTY_HINT, STOCK_CHECK_HINT } from './outcome';
import type { Location, LocationInput, LocationType } from './types';

const FIELDS = ['warehouseId', 'code', 'type'];
const CODE = /^[A-Z0-9][A-Z0-9_.-]{0,63}$/;

export interface WarehouseOption {
  value: string;
  label: string;
}

interface Failure {
  messages: string[];
  unconfirmed: boolean;
  conflict: boolean;
}

interface LocationFormProps {
  /** The location to edit; undefined creates a new one. */
  location?: Location;
  warehouses: WarehouseOption[];
  initialWarehouseId?: string;
  submitLabel: string;
  cancelTo: string;
  /** Rejects with the API error; the form shows it. */
  onSubmit: (input: LocationInput) => Promise<Location>;
  /** `stillOpen` is false if the user has left the form while it was saved. */
  onSaved: (location: Location, stillOpen: boolean) => void;
  /** Shown next to the message when the location was changed by someone else. */
  conflictAction?: ReactNode;
}

/** UC-WAREHOUSE-006, UC-WAREHOUSE-008 */
export function LocationForm({
  location,
  warehouses,
  initialWarehouseId,
  submitLabel,
  cancelTo,
  onSubmit,
  onSaved,
  conflictAction,
}: LocationFormProps) {
  const [failure, setFailure] = useState<Failure>();
  const mounted = useRef(false);
  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
    };
  }, []);
  const form = useForm({
    initialValues: {
      warehouseId: (location?.warehouseId ?? initialWarehouseId ?? null) as string | null,
      code: location?.code ?? '',
      type: (location?.type ?? null) as LocationType | null,
    },
    validate: {
      warehouseId: (v) => (v ? null : 'Select a warehouse'),
      code: (v) =>
        CODE.test(v.trim().toUpperCase())
          ? null
          : 'Use 1 to 64 letters, digits, _ . or -, starting with a letter or digit',
      type: (v) => (v ? null : 'Select a type'),
    },
  });

  const save = async ({ warehouseId, code, type }: typeof form.values) => {
    if (!warehouseId || !type) return;
    setFailure(undefined);
    try {
      const saved = await onSubmit({ warehouseId, code: code.trim().toUpperCase(), type });
      onSaved(saved, mounted.current);
    } catch (error) {
      if (!mounted.current) {
        // the form is gone, so it cannot show the failure
        const outcome = isUnconfirmed(error)
          ? 'We could not confirm that the location was saved'
          : 'The location was not saved';
        notifications.show({
          color: 'red',
          message: `${code.trim().toUpperCase()}: ${outcome}. ${errorMessage(error)}`,
        });
        return;
      }
      const problem = codeOf(error);
      if (problem === 'DUPLICATE_LOCATION_CODE') {
        form.setErrors({ code: errorMessage(error) });
        return;
      }
      const conflict = problem === 'CONCURRENT_MODIFICATION';
      const mapped = applyProblemToForm(form, error, FIELDS);
      const messages = conflict ? [CHANGED_MESSAGE] : mapped;
      if (problem === 'LOCATION_NOT_EMPTY') messages.push(NOT_EMPTY_HINT);
      if (location && problem === 'SERVICE_UNAVAILABLE') messages.push(STOCK_CHECK_HINT);
      setFailure({ messages, conflict, unconfirmed: isUnconfirmed(error) });
    }
  };

  return (
    <form onSubmit={(event) => form.onSubmit(save)(event)} noValidate>
      <Stack maw={720}>
        {failure && failure.messages.length > 0 && (
          <Alert
            color="red"
            role="alert"
            title={
              failure.unconfirmed
                ? 'We could not confirm that the location was saved'
                : 'The location was not saved'
            }
          >
            <Stack gap="xs" align="flex-start">
              {failure.messages.map((message) => (
                <span key={message}>{message}</span>
              ))}
              {failure.unconfirmed && <span>Check the locations before you try again.</span>}
              {failure.conflict && conflictAction}
            </Stack>
          </Alert>
        )}
        {/* what is typed during a save would be lost */}
        <Fieldset variant="unstyled" disabled={form.submitting} miw={0}>
          <Stack>
            <Select
              label="Warehouse"
              description={location ? 'The warehouse cannot be changed.' : undefined}
              withAsterisk
              searchable
              data={warehouses}
              {...form.getInputProps('warehouseId')}
              disabled={location !== undefined || form.submitting}
            />
            <TextInput
              label="Code"
              description="Unique within the warehouse, for example A-01-03. Stored in upper case."
              withAsterisk
              {...form.getInputProps('code')}
            />
            <Select
              label="Type"
              description={
                location
                  ? 'The type can only be changed while the location holds no stock.'
                  : undefined
              }
              withAsterisk
              allowDeselect={false}
              data={TYPE_OPTIONS}
              {...form.getInputProps('type')}
              disabled={form.submitting}
            />
          </Stack>
        </Fieldset>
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
