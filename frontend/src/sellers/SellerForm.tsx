import { Alert, Button, Group, SimpleGrid, Stack, TextInput } from '@mantine/core';
import { useForm } from '@mantine/form';
import { useState } from 'react';
import { Link } from 'react-router-dom';
import {
  ADDRESS_FIELDS,
  addressValidation,
  optional,
  required,
  toAddress,
  toAddressValues,
} from '../address/address';
import { AddressFields } from '../address/AddressFields';
import { compactPhone, phoneValidation } from '../address/phone';
import { applyProblemToForm } from '../api/problemForm';
import { codeOf, isUnconfirmed } from '../inbound/outcome';
import type { Seller, SellerInput } from './types';

const FIELDS = ['companyName', 'contactName', 'phone', 'taxNumber', ...ADDRESS_FIELDS];

/** The change may be an earlier save of the admin, one of the seller, or the background sync. */
const CHANGED_MESSAGE =
  'This seller was changed in the meantime, for example by an earlier attempt of yours, by the seller or by the account sync. Reload it and check it.';

interface SellerFormProps {
  /** The stored seller; its `version` goes with the save. */
  seller: Seller;
  cancelTo: string;
  /** Rejects with the API error; the form shows it. */
  onSubmit: (input: SellerInput) => Promise<void>;
  /** Throws away what is typed and loads the stored seller. */
  onReload: () => void;
}

/** UC-SELLER-009 */
export function SellerForm({ seller, cancelTo, onSubmit, onReload }: SellerFormProps) {
  const [failure, setFailure] = useState<{
    messages: string[];
    conflict: boolean;
    unconfirmed: boolean;
  }>();
  const form = useForm({
    initialValues: {
      companyName: seller.companyName,
      contactName: seller.contactName,
      phone: seller.phone,
      taxNumber: seller.taxNumber ?? '',
      address: toAddressValues(seller.address),
    },
    validate: {
      companyName: required('the company name', 200),
      contactName: required('a contact person', 200),
      phone: phoneValidation,
      taxNumber: optional(50),
      address: addressValidation,
    },
  });

  const submit = form.onSubmit(async ({ address, ...values }) => {
    setFailure(undefined);
    try {
      await onSubmit({
        companyName: values.companyName.trim(),
        contactName: values.contactName.trim(),
        phone: compactPhone(values.phone),
        // left out, the server clears it
        taxNumber: values.taxNumber.trim() || undefined,
        address: toAddress(address),
        version: seller.version,
      });
    } catch (error) {
      const conflict = codeOf(error) === 'CONCURRENT_MODIFICATION';
      const messages = applyProblemToForm(form, error, FIELDS);
      setFailure({
        messages: conflict ? [CHANGED_MESSAGE] : messages,
        conflict,
        unconfirmed: isUnconfirmed(error),
      });
    }
  });

  return (
    <form onSubmit={submit} noValidate>
      <Stack maw={720}>
        {failure && failure.messages.length > 0 && (
          <Alert
            color="red"
            role="alert"
            title={
              failure.unconfirmed
                ? 'We could not confirm that the seller was saved'
                : 'The seller was not saved'
            }
          >
            <Stack gap="xs" align="flex-start">
              {failure.messages.map((message) => (
                <span key={message}>{message}</span>
              ))}
              {failure.unconfirmed && <span>Reload the seller to see what is stored.</span>}
              {(failure.conflict || failure.unconfirmed) && (
                <Button variant="default" onClick={onReload}>
                  Discard my changes and reload
                </Button>
              )}
            </Stack>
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
            Save changes
          </Button>
          <Button component={Link} to={cancelTo} variant="default">
            Cancel
          </Button>
        </Group>
      </Stack>
    </form>
  );
}
