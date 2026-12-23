import { Alert, Button, Group, Select, SimpleGrid, Stack, TextInput } from '@mantine/core';
import { useForm } from '@mantine/form';
import { useState } from 'react';
import { applyProblemToForm } from '../api/problemForm';
import type { ApplicationInput, OwnApplication } from './api';
import { COUNTRY_OPTIONS } from './countries';

const FIELDS = [
  'companyName',
  'contactName',
  'phone',
  'taxNumber',
  'address.line1',
  'address.line2',
  'address.city',
  'address.postalCode',
  'address.region',
  'address.country',
];

const required = (label: string, max: number) => (value: string) =>
  value.trim() === '' ? `Enter ${label}` : optional(max)(value);
const optional = (max: number) => (value: string) =>
  value.trim().length > max ? `At most ${max} characters` : null;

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
      address: {
        line1: previous?.address.line1 ?? '',
        line2: previous?.address.line2 ?? '',
        city: previous?.address.city ?? '',
        postalCode: previous?.address.postalCode ?? '',
        region: previous?.address.region ?? '',
        country: (previous?.address.country ?? null) as string | null,
      },
    },
    validate: {
      companyName: required('the company name', 200),
      contactName: required('a contact person', 200),
      phone: (v) =>
        /^\+[1-9][0-9]{1,14}$/.test(compactPhone(v))
          ? null
          : 'Enter the number with + and the country code, e.g. +905551234567',
      taxNumber: optional(50),
      address: {
        line1: required('the street', 200),
        line2: optional(200),
        city: required('the city', 100),
        postalCode: optional(20),
        region: optional(100),
        country: (v) => (v ? null : 'Select a country'),
      },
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
        address: {
          line1: address.line1.trim(),
          line2: address.line2.trim() || undefined,
          city: address.city.trim(),
          postalCode: address.postalCode.trim() || undefined,
          region: address.region.trim() || undefined,
          country: address.country ?? '',
        },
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
        <TextInput
          label="Street and number"
          withAsterisk
          {...form.getInputProps('address.line1')}
        />
        <TextInput label="Address line 2" {...form.getInputProps('address.line2')} />
        <SimpleGrid cols={{ base: 1, sm: 2 }}>
          <TextInput label="Postal code" {...form.getInputProps('address.postalCode')} />
          <TextInput label="City" withAsterisk {...form.getInputProps('address.city')} />
          <TextInput label="Region" {...form.getInputProps('address.region')} />
          <Select
            label="Country"
            withAsterisk
            searchable
            data={COUNTRY_OPTIONS}
            {...form.getInputProps('address.country')}
          />
        </SimpleGrid>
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
