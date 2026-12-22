import { TextInput } from '@mantine/core';
import { useState } from 'react';

interface SearchInputProps {
  label: string;
  placeholder?: string;
  value: string | undefined;
  /** Called with the trimmed text on Enter or blur; undefined when the input is empty. */
  onChange: (value: string | undefined) => void;
  /** Returns an error message for text that must not be searched for. */
  validate?: (value: string) => string | undefined;
}

/**
 * Text filter of a list. Like `DateRangeFilter`, the typed text stays local until it is finished,
 * and outside changes of `value` (back navigation, "clear filters") replace it.
 */
export function SearchInput({ label, placeholder, value, onChange, validate }: SearchInputProps) {
  const [draft, setDraft] = useState(value ?? '');
  const [seen, setSeen] = useState(value);
  if (seen !== value) {
    setSeen(value);
    setDraft(value ?? '');
  }
  const text = draft.trim();
  const error = text ? validate?.(text) : undefined;
  const commit = () => {
    if (!error && text !== (value ?? '')) onChange(text || undefined);
  };
  return (
    <TextInput
      label={label}
      placeholder={placeholder}
      value={draft}
      error={error}
      onChange={(e) => setDraft(e.currentTarget.value)}
      onBlur={commit}
      onKeyDown={(e) => {
        if (e.key === 'Enter') commit();
      }}
    />
  );
}
