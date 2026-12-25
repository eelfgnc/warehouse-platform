import { Button, Select, Stack } from '@mantine/core';
import { useState } from 'react';
import { errorMessage } from '../api/problemMessages';

// an "all" entry instead of a clear button, which would be too small to touch
const ALL = '';

interface Props {
  label: string;
  allLabel: string;
  nothingFound: string;
  value: string | undefined;
  /** Text of the chosen entry, which need not be among the found ones; the ID while unknown. */
  valueLabel: string | undefined;
  /** What the server found for the term. */
  options: { value: string; label: string }[];
  /** The typed text that the server is to search for; empty while nothing new was typed. */
  onTerm: (term: string) => void;
  onChange: (value: string | undefined) => void;
  /** More entries match than are listed. */
  more: boolean;
  searching: boolean;
  error: unknown;
  onRetry: () => void;
}

/** A list filter whose entries are searched on the server: there may be very many. */
export function FilterSelect({
  label,
  allLabel,
  nothingFound,
  value,
  valueLabel,
  options,
  onTerm,
  onChange,
  more,
  searching,
  error,
  onRetry,
}: Props) {
  // empty while nothing is chosen, so that typing starts a search at once
  const selected = value ? (valueLabel ?? value) : '';
  const [search, setSearch] = useState(selected);
  const [seen, setSeen] = useState(selected);
  if (seen !== selected) {
    setSeen(selected);
    setSearch(selected);
  }
  const typed = search !== selected && search.trim() !== '';
  // while something is typed only matches are offered, so that Enter takes the first one
  const data = typed
    ? options
    : [
        { value: ALL, label: allLabel },
        ...(value && !options.some((o) => o.value === value) ? [{ value, label: selected }] : []),
        ...options,
      ];

  return (
    <Stack gap={4} align="flex-start">
      <Select
        label={label}
        searchable
        allowDeselect={false}
        selectFirstOptionOnChange
        w={280}
        searchValue={search}
        onSearchChange={(text) => {
          setSearch(text);
          onTerm(text === selected ? '' : text.trim());
        }}
        // typing replaces the chosen text; the click would otherwise drop the selection again
        onFocus={(e) => e.currentTarget.select()}
        onClick={(e) => e.currentTarget.select()}
        filter={(input) => input.options}
        data={data}
        value={value ?? null}
        placeholder={allLabel}
        description={more ? 'Not all are listed: type to search' : undefined}
        nothingFoundMessage={searching ? 'Searching…' : nothingFound}
        error={error ? errorMessage(error) : undefined}
        onChange={(next) => {
          onTerm('');
          setSearch(next ? (data.find((o) => o.value === next)?.label ?? next) : '');
          onChange(next || undefined);
        }}
      />
      {error ? (
        <Button variant="default" onClick={onRetry}>
          Load {label.toLowerCase()}s again
        </Button>
      ) : null}
    </Stack>
  );
}
