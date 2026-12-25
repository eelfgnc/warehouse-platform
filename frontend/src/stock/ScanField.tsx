import { Button, Group, TextInput } from '@mantine/core';
import { useRef, useState } from 'react';

interface Props {
  /** The barcode that is searched for. */
  value: string | undefined;
  /** Called with the trimmed text on Enter; undefined for an empty field. */
  onScan: (barcode: string | undefined) => void;
}

/**
 * The target of a hand scanner, which types a barcode and Enter. The field keeps the focus with its
 * text selected, so the next scan replaces it without a touch.
 */
export function ScanField({ value, onScan }: Props) {
  const input = useRef<HTMLInputElement>(null);
  const [draft, setDraft] = useState(value ?? '');
  const [seen, setSeen] = useState(value);
  if (seen !== value) {
    setSeen(value);
    setDraft(value ?? '');
  }
  return (
    <form
      role="search"
      onSubmit={(e) => {
        e.preventDefault();
        onScan(draft.trim() || undefined);
        input.current?.focus();
        input.current?.select();
      }}
    >
      <Group align="flex-end">
        <TextInput
          ref={input}
          label="Barcode"
          description="Scan, or type the whole barcode (capital and small letters count)"
          autoFocus
          autoComplete="off"
          autoCapitalize="off"
          spellCheck={false}
          w={{ base: '100%', xs: 320 }}
          value={draft}
          onChange={(e) => setDraft(e.currentTarget.value)}
          onFocus={(e) => e.currentTarget.select()}
        />
        <Button type="submit">Find unit</Button>
      </Group>
    </form>
  );
}
