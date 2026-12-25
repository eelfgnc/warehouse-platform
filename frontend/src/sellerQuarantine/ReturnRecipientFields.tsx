import { Alert, Button, SimpleGrid, Stack, Text, TextInput } from '@mantine/core';
import type { UseFormReturnType } from '@mantine/form';
import type { RefObject } from 'react';
import { AddressFields } from '../address/AddressFields';
import { errorMessage } from '../api/problemMessages';
import type { DecisionValues } from './recipientValues';
import { useRecipientPrefill, type Prefill } from './useRecipientPrefill';

export function ReturnRecipientFields({
  form,
  prefillRef,
}: {
  form: UseFormReturnType<DecisionValues>;
  prefillRef: RefObject<Prefill>;
}) {
  const { profile, application } = useRecipientPrefill(form, prefillRef);
  const failed = profile.error ?? application.error;

  return (
    <Stack>
      <Text size="sm" c="dimmed">
        Filled in from your company profile where possible. You can change it to any address.
      </Text>
      {(profile.isLoading || application.isLoading) && (
        <Text size="sm" role="status">
          Loading your details...
        </Text>
      )}
      {failed && (
        <Alert color="yellow" role="alert" title="Not everything could be filled in">
          <Stack gap="xs" align="flex-start">
            <span>{errorMessage(failed)} You can enter the details yourself.</span>
            <Button
              variant="default"
              size="xs"
              onClick={() => {
                if (profile.error) void profile.refetch();
                if (application.error) void application.refetch();
              }}
            >
              Load my details again
            </Button>
          </Stack>
        </Alert>
      )}
      <TextInput label="Name" withAsterisk {...form.getInputProps('returnRecipient.name')} />
      <SimpleGrid cols={{ base: 1, sm: 2 }}>
        <TextInput
          type="tel"
          label="Phone"
          description="With + and the country code"
          withAsterisk
          {...form.getInputProps('returnRecipient.phone')}
        />
        <TextInput
          type="email"
          label="E-mail"
          description="Of the recipient"
          withAsterisk
          {...form.getInputProps('returnRecipient.email')}
        />
      </SimpleGrid>
      <AddressFields
        postalCodeRequired
        inputProps={(path) => form.getInputProps(`returnRecipient.${path}`)}
      />
    </Stack>
  );
}
