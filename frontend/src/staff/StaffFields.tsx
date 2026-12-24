import { Select, SimpleGrid, TextInput } from '@mantine/core';
import type { useForm } from '@mantine/form';
import { ROLE_OPTIONS } from './labels';

type Field = 'firstName' | 'lastName' | 'username' | 'email' | 'role';

interface StaffFieldsProps {
  inputProps: (field: Field) => ReturnType<ReturnType<typeof useForm>['getInputProps']>;
  saving: boolean;
  /** Why the username cannot be changed; without it the field is open. */
  usernameLocked?: string;
}

/** The data of a staff member, for creation and correction. */
export function StaffFields({ inputProps, saving, usernameLocked }: StaffFieldsProps) {
  return (
    <>
      <SimpleGrid cols={{ base: 1, sm: 2 }}>
        <TextInput label="First name" withAsterisk {...inputProps('firstName')} />
        <TextInput label="Last name" withAsterisk {...inputProps('lastName')} />
      </SimpleGrid>
      <TextInput
        label="Username"
        description={usernameLocked ?? 'Used to sign in. Stored in lower case.'}
        autoCapitalize="none"
        autoComplete="off"
        withAsterisk
        {...inputProps('username')}
        disabled={usernameLocked !== undefined}
      />
      <TextInput
        type="email"
        label="E-mail"
        description="No e-mail is sent to this address."
        autoComplete="off"
        withAsterisk
        {...inputProps('email')}
      />
      <Select
        label="Role"
        withAsterisk
        allowDeselect={false}
        data={ROLE_OPTIONS}
        {...inputProps('role')}
        disabled={saving}
      />
    </>
  );
}
