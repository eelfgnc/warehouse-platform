import { Select, SimpleGrid, TextInput } from '@mantine/core';
import { COUNTRY_OPTIONS } from './countries';

/** The inputs of an address; the form keeps the values under `address`. */
export function AddressFields({
  inputProps,
  postalCodeRequired = false,
}: {
  inputProps: (path: string) => object;
  /** Where the address is only complete with it (a return to the seller). */
  postalCodeRequired?: boolean;
}) {
  return (
    <>
      <TextInput label="Street and number" withAsterisk {...inputProps('address.line1')} />
      <TextInput label="Address line 2" {...inputProps('address.line2')} />
      <SimpleGrid cols={{ base: 1, sm: 2 }}>
        <TextInput
          label="Postal code"
          withAsterisk={postalCodeRequired}
          {...inputProps('address.postalCode')}
        />
        <TextInput label="City" withAsterisk {...inputProps('address.city')} />
        <TextInput label="Region" {...inputProps('address.region')} />
        <Select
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
