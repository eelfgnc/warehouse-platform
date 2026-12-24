import { Alert, Anchor, Button, Fieldset, Group, MultiSelect, Stack } from '@mantine/core';
import { useForm } from '@mantine/form';
import { Link } from 'react-router-dom';
import { STAFF_FIELD_RULES } from './fieldRules';
import { StaffFields } from './StaffFields';
import type { StaffInput, StaffRole } from './types';

export interface StaffFailure {
  title: string;
  messages: string[];
  /** Where to look for a member that an attempt may have left behind. */
  lookup?: string;
}

interface StaffFormProps {
  warehouses: { value: string; label: string }[];
  cancelTo: string;
  saving: boolean;
  failure?: StaffFailure;
  /** Resolves with the field errors of the answer. */
  onSubmit: (input: StaffInput) => Promise<Record<string, string>>;
}

/** UC-WAREHOUSE-010 */
export function StaffForm({ warehouses, cancelTo, saving, failure, onSubmit }: StaffFormProps) {
  const form = useForm({
    initialValues: {
      firstName: '',
      lastName: '',
      username: '',
      email: '',
      role: null as StaffRole | null,
      warehouseIds: [] as string[],
    },
    validate: {
      ...STAFF_FIELD_RULES,
      warehouseIds: (v) => (v.length > 0 ? null : 'Select at least one warehouse'),
    },
  });

  return (
    <form
      noValidate
      onSubmit={form.onSubmit(async (values) => {
        if (!values.role) return;
        const errors = await onSubmit({
          firstName: values.firstName.trim(),
          lastName: values.lastName.trim(),
          username: values.username.trim().toLowerCase(),
          email: values.email.trim().toLowerCase(),
          role: values.role,
          warehouseIds: values.warehouseIds,
        });
        form.setErrors(errors);
      })}
    >
      <Stack maw={720}>
        {failure && (
          <Alert color="red" role="alert" title={failure.title}>
            <Stack gap="xs" align="flex-start">
              {failure.messages.map((message) => (
                <span key={message}>{message}</span>
              ))}
              {failure.lookup && (
                <Anchor component={Link} to={failure.lookup}>
                  Look in the staff list
                </Anchor>
              )}
            </Stack>
          </Alert>
        )}
        {/* what is typed during a save would be lost */}
        <Fieldset variant="unstyled" disabled={saving} miw={0}>
          <Stack>
            <StaffFields inputProps={form.getInputProps} saving={saving} />
            <MultiSelect
              label="Warehouses"
              description="Only active warehouses can be chosen."
              withAsterisk
              searchable
              data={warehouses}
              nothingFoundMessage="No other active warehouse matches"
              {...form.getInputProps('warehouseIds')}
              disabled={saving}
            />
          </Stack>
        </Fieldset>
        <Group>
          <Button type="submit" loading={saving}>
            Create account
          </Button>
          <Button component={Link} to={cancelTo} variant="default">
            Cancel
          </Button>
        </Group>
      </Stack>
    </form>
  );
}
