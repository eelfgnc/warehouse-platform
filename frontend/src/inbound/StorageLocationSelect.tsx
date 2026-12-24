import { Select } from '@mantine/core';
import { useDebouncedValue } from '@mantine/hooks';
import { useState, type ReactNode } from 'react';
import { errorMessage } from '../api/problemMessages';
import { useStorageLocations } from '../locations/api';
import type { Placement } from './putAwayValues';

interface Props {
  warehouseId: string;
  label: string;
  value: Placement['location'];
  onChange: (value: Placement['location']) => void;
  error?: ReactNode;
}

/** Picks one active storage location by searching for its code, which may also be scanned. */
export function StorageLocationSelect({ warehouseId, label, value, onChange, error }: Props) {
  const selected = value?.code ?? '';
  const [search, setSearch] = useState(selected);
  // the text of the chosen location is not a search
  const term = search === selected ? '' : search.trim().toUpperCase();
  const [debounced] = useDebouncedValue(term, 300);
  const locations = useStorageLocations(warehouseId, debounced);
  const found = locations.data?.content ?? [];
  const more = (locations.data?.page.totalElements ?? 0) > found.length;
  const searching = locations.isFetching || term !== debounced;

  // While the answer is on its way the old options must not be picked for a new code; the code that
  // was typed in full comes first, so that Enter takes it.
  const options = found
    .filter((location) => location.code.toUpperCase().startsWith(term))
    .sort((a, b) => Number(b.code.toUpperCase() === term) - Number(a.code.toUpperCase() === term))
    .map((location) => ({ value: location.id, label: location.code }));
  if (value && !term && !options.some((option) => option.value === value.id)) {
    options.unshift({ value: value.id, label: value.code });
  }

  return (
    <Select
      aria-label={label}
      placeholder="Scan or type a location code"
      description={more ? 'Not all locations are listed: type the code' : undefined}
      searchable
      allowDeselect={false}
      selectFirstOptionOnChange
      w={300}
      searchValue={search}
      onSearchChange={setSearch}
      filter={(input) => input.options}
      data={options}
      value={value?.id ?? null}
      nothingFoundMessage={searching ? 'Searching…' : 'No storage location matches'}
      error={locations.error ? errorMessage(locations.error) : error}
      onDropdownOpen={() => {
        // a failed search is tried again
        if (locations.error) void locations.refetch();
      }}
      onChange={(id) => {
        const option = options.find((o) => o.value === id);
        onChange(option ? { id: option.value, code: option.label } : null);
        setSearch(option?.label ?? '');
      }}
    />
  );
}
