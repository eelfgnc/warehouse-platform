import { Alert, Button, Group, SimpleGrid, Stack, TextInput } from '@mantine/core';
import { useForm } from '@mantine/form';
import { useState } from 'react';
import {
  ADDRESS_FIELDS,
  addressValidation,
  optional,
  required,
  toAddress,
  toAddressValues,
} from '../address/address';
import { AddressFields } from '../address/AddressFields';
import { applyProblemToForm } from '../api/problemForm';
import type { ApplicationInput, OwnApplication } from './api';

const FIELDS = ['companyName', 'contactName', 'phone', 'taxNumber', ...ADDRESS_FIELDS];

interface ApplicationFormProps {
  /** A rejected application to start from. */
  previous?: OwnApplication;
  onSubmit: (input: ApplicationInput) => Promise<void>;
  onCancel?: () => void;
}

/** UC-SELLER-001 */
export function ApplicationForm({ previous, onSubmit, onCancel }: ApplicationFormProps) {
  const [formErrors, setFormErrors] = useState<string[]>([]);
  const form = useForm({
    initialValues: {
      companyName: previous?.companyName ?? '',
      contactName: previous?.contactName ?? '',
      phone: previous?.phone ?? '',
      taxNumber: previous?.taxNumber ?? '',
      address: toAddressValues(previous?.address),
    },
    validate: {
      companyName: required('the company name', 200),
      contactName: required('a contact person', 200),
      phone: (v) =>
        /^\+[1-9][0-9]{1,14}$/.test(compactPhone(v))
          ? null
          : 'Enter the number with + and the country code, e.g. +905551234567',
      taxNumber: optional(50),
      address: addressValidation,
    },
  });

  const submit = form.onSubmit(async ({ address, ...values }) => {
    setFormErrors([]);
    try {
      await onSubmit({
        companyName: values.companyName.trim(),
        contactName: values.contactName.trim(),
        phone: compactPhone(values.phone),
        taxNumber: values.taxNumber.trim() || undefined,
        address: toAddress(address),
      });
    } catch (error) {
      setFormErrors(applyProblemToForm(form, error, FIELDS));
    }
  });

  return (
    <form onSubmit={submit} noValidate>
      <Stack>
        {formErrors.length > 0 && (
          <Alert color="red" role="alert" title="The application was not sent">
            {formErrors.map((message) => (
              <div key={message}>{message}</div>
            ))}
          </Alert>
        )}
        <TextInput label="Company name" withAsterisk {...form.getInputProps('companyName')} />
        <SimpleGrid cols={{ base: 1, sm: 2 }}>
          <TextInput label="Contact person" withAsterisk {...form.getInputProps('contactName')} />
          <TextInput
            label="Phone"
            type="tel"
            placeholder="+905551234567"
            withAsterisk
            {...form.getInputProps('phone')}
          />
        </SimpleGrid>
        <TextInput label="Tax number" {...form.getInputProps('taxNumber')} />
        <AddressFields inputProps={form.getInputProps} />
        <Group>
          <Button type="submit" loading={form.submitting}>
            Send application
          </Button>
          {onCancel && (
            <Button variant="default" onClick={onCancel}>
              Cancel
            </Button>
          )}
        </Group>
      </Stack>
    </form>
  );
}

/** People write phone numbers with spaces, brackets and dashes; the server wants digits only. */
function compactPhone(value: string): string {
  return value.replace(/[\s()/.-]/g, '');
}
