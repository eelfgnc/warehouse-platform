import { Select, SimpleGrid, TextInput, type SelectProps } from '@mantine/core';
import { memo, useLayoutEffect, useRef, useState } from 'react';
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
        <CountryField {...inputProps('address.country')} />
      </SimpleGrid>
    </>
  );
}

type Handlers = Pick<SelectProps, 'onChange' | 'onFocus' | 'onBlur'>;

/**
 * Renders the country select only when what it shows changes: it keeps about 250 options in the
 * DOM, and a form hands every field new event handlers on every keystroke (#328). The options stay
 * mounted, because the keyboard needs them the moment the list opens.
 */
function CountryField({ onChange, onFocus, onBlur, ...shown }: SelectProps) {
  const latest = useRef<Handlers>({});
  useLayoutEffect(() => {
    latest.current = { onChange, onFocus, onBlur };
  });
  // The same functions for the life of the field, which always call the newest handlers.
  const [handlers] = useState<Handlers>(() => ({
    onChange: (value, option) => latest.current.onChange?.(value, option),
    onFocus: (event) => latest.current.onFocus?.(event),
    onBlur: (event) => latest.current.onBlur?.(event),
  }));
  return <CountrySelect {...shown} {...handlers} />;
}

const CountrySelect = memo(function CountrySelect(props: SelectProps) {
  return <Select label="Country" withAsterisk searchable data={COUNTRY_OPTIONS} {...props} />;
});
