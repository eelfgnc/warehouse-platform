import { Group, TextInput } from '@mantine/core';
import { useState, type ChangeEvent, type KeyboardEvent } from 'react';
import { isIsoDate, isValidDateRange, type DateRange } from './dateRange';

interface DateRangeFilterProps {
  value: DateRange;
  /**
   * Called with a finished, valid range when an input loses focus or Enter is pressed; empty
   * inputs become undefined bounds. A range whose end is before its start is not reported.
   */
  onChange: (range: DateRange) => void;
  fromLabel?: string;
  toLabel?: string;
}

/**
 * `from` / `to` date inputs of a list. The picked dates are calendar dates; filters on instants
 * (`createdFrom` / `createdTo`) are converted by `dateFilter` in `useListState` (see `toInstant`).
 * The typed text stays in local state: while a year is typed the browser reports `0002-03-10`,
 * `0020-03-10`, ..., which must not reach the URL. Outside changes of `value` (back navigation,
 * "reset filters") replace the text.
 */
export function DateRangeFilter({
  value,
  onChange,
  fromLabel = 'From',
  toLabel = 'To',
}: DateRangeFilterProps) {
  const [draft, setDraft] = useState({ from: value.from ?? '', to: value.to ?? '' });
  // Replace the text when `value` changes from outside (adjusting state while rendering).
  const [seen, setSeen] = useState({ from: value.from, to: value.to });
  if (seen.from !== value.from || seen.to !== value.to) {
    setSeen({ from: value.from, to: value.to });
    setDraft({ from: value.from ?? '', to: value.to ?? '' });
  }

  const bound = (text: string) => (isIsoDate(text) ? text : undefined);
  const drafted: DateRange = { from: bound(draft.from), to: bound(draft.to) };
  const invalid = !isValidDateRange(drafted);

  const commit = () => {
    if (invalid) return;
    if (drafted.from === value.from && drafted.to === value.to) return;
    onChange(drafted);
  };
  const change = (key: keyof DateRange) => (e: ChangeEvent<HTMLInputElement>) => {
    const text = e.currentTarget.value;
    setDraft((d) => ({ ...d, [key]: text }));
  };
  const enter = (e: KeyboardEvent<HTMLInputElement>) => {
    if (e.key === 'Enter') commit();
  };

  return (
    <Group align="flex-start">
      <TextInput
        type="date"
        label={fromLabel}
        value={draft.from}
        onChange={change('from')}
        onBlur={commit}
        onKeyDown={enter}
      />
      <TextInput
        type="date"
        label={toLabel}
        value={draft.to}
        onChange={change('to')}
        onBlur={commit}
        onKeyDown={enter}
        error={invalid ? `"${toLabel}" must not be before "${fromLabel}"` : undefined}
      />
    </Group>
  );
}
