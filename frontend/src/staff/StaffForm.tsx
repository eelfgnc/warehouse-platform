import {
  Alert,
  Anchor,
  Button,
  Fieldset,
  Group,
  MultiSelect,
  Select,
  SimpleGrid,
  Stack,
  TextInput,
} from '@mantine/core';
import { useForm } from '@mantine/form';
import { Link } from 'react-router-dom';
import { required } from '../address/address';
import { ROLE_OPTIONS } from './labels';
import type { StaffInput, StaffRole } from './types';

const USERNAME = /^[a-z0-9._-]{3,255}$/;
const EMAIL = /^[^\s@]+@[^\s@]+$/;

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
      firstName: required('the first name', 100),
      lastName: required('the last name', 100),
      username: (v) =>
        USERNAME.test(v.trim().toLowerCase())
          ? null
          : 'Use 3 to 255 letters, digits, dots, underscores or hyphens',
      email: (v) =>
        EMAIL.test(v.trim()) && v.trim().length <= 254 ? null : 'Enter a valid e-mail address',
      role: (v) => (v ? null : 'Select a role'),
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
            <SimpleGrid cols={{ base: 1, sm: 2 }}>
              <TextInput label="First name" withAsterisk {...form.getInputProps('firstName')} />
              <TextInput label="Last name" withAsterisk {...form.getInputProps('lastName')} />
            </SimpleGrid>
            <TextInput
              label="Username"
              description="Used to sign in. Stored in lower case."
              autoCapitalize="none"
              autoComplete="off"
              withAsterisk
              {...form.getInputProps('username')}
            />
            <TextInput
              type="email"
              label="E-mail"
              description="No e-mail is sent to this address."
              autoComplete="off"
              withAsterisk
              {...form.getInputProps('email')}
            />
            <Select
              label="Role"
              withAsterisk
              data={ROLE_OPTIONS}
              {...form.getInputProps('role')}
              disabled={saving}
            />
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
