import { SimpleGrid, TextInput } from '@mantine/core';
import { StableSelect } from '../components/StableSelect';
import { COUNTRY_OPTIONS } from './countries';

/** The inputs of an address; the form keeps the values under `address`. */
export function AddressFields({ inputProps }: { inputProps: (path: string) => object }) {
  return (
    <>
      <TextInput label="Street and number" withAsterisk {...inputProps('address.line1')} />
      <TextInput label="Address line 2" {...inputProps('address.line2')} />
      <SimpleGrid cols={{ base: 1, sm: 2 }}>
        <TextInput label="Postal code" {...inputProps('address.postalCode')} />
        <TextInput label="City" withAsterisk {...inputProps('address.city')} />
        <TextInput label="Region" {...inputProps('address.region')} />
        <StableSelect
          label="Country"
          withAsterisk
          searchable
          data={COUNTRY_OPTIONS}
          {...inputProps('address.country')}
        />
      </SimpleGrid>
    </>
  );
}
