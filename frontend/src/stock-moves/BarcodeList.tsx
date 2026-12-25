import { Alert, Button, Group, Paper, Stack, Text, TextInput } from '@mantine/core';
import { useState, type ReactNode, type Ref } from 'react';
import { Wrap } from '../stock/Wrap';
import { MAX_UNITS } from './moveValues';

interface Props {
  barcodes: string[];
  /** By barcode: why the server refused it. */
  problems: Record<string, string>;
  scan: string;
  error: ReactNode;
  disabled: boolean;
  inputRef: Ref<HTMLInputElement>;
  onScanText: (text: string) => void;
  onChange: (barcodes: string[]) => void;
  /** How many one request takes. */
  max?: number;
  /** How the list and its limit are worded. */
  words?: { units: string; full: string };
}

const MOVE_WORDS = {
  units: 'to move',
  full: `one move holds at most ${MAX_UNITS} units. Move these first.`,
};

/** So many rows are drawn at once; a long list would make every further scan slow. */
const SHOWN = 100;

/** What the last scan did. The number makes a repeated answer be announced again. */
interface Answer {
  number: number;
  refused: boolean;
  text: string;
}

/** The units to move, one scan each (UC-INVENTORY-021 BR-8). */
export function BarcodeList({
  barcodes,
  problems,
  scan,
  error,
  disabled,
  inputRef,
  onScanText,
  onChange,
  max = MAX_UNITS,
  words = MOVE_WORDS,
}: Props) {
  const [all, setAll] = useState(false);
  const [answer, setAnswer] = useState<Answer>();
  const tell = (refused: boolean, text: string) =>
    setAnswer((last) => ({ number: (last?.number ?? 0) + 1, refused, text }));

  const scanned = (raw: string) => {
    // blanks around a barcode do not count, the case of letters does (TL-14)
    const barcode = raw.trim();
    if (!barcode) return;
    onScanText('');
    if (barcodes.includes(barcode)) tell(true, `${barcode} is already in the list.`);
    else if (barcodes.length >= max) {
      tell(true, `${barcode} was not added: ${words.full}`);
    } else {
      onChange([...barcodes, barcode]);
      tell(false, `${barcode} added.`);
    }
  };

  // the newest first, where the eyes are; refused ones are always drawn
  const rows = [...barcodes]
    .reverse()
    .filter((barcode, index) => all || index < SHOWN || barcode in problems);

  return (
    <Stack gap="xs">
      <TextInput
        ref={inputRef}
        label="Scan a unit barcode"
        description="Scan, or type the whole barcode and press Enter (capital and small letters count)"
        autoComplete="off"
        autoCapitalize="off"
        spellCheck={false}
        maw={420}
        disabled={disabled}
        value={scan}
        error={error}
        errorProps={{ role: 'alert' }}
        onChange={(e) => onScanText(e.currentTarget.value)}
        onKeyDown={(e) => {
          if (e.key !== 'Enter') return;
          e.preventDefault();
          scanned(e.currentTarget.value);
        }}
      />
      {answer && (
        <Alert
          key={answer.number}
          color={answer.refused ? 'red' : 'green'}
          role={answer.refused ? 'alert' : 'status'}
        >
          <Wrap>{answer.text}</Wrap>
        </Alert>
      )}
      <Text fw={500}>
        {barcodes.length} of at most {max} units {words.units}
      </Text>
      {rows.map((barcode) => (
        <Paper
          key={barcode}
          withBorder
          p="xs"
          role="group"
          aria-label={`Unit ${barcode}`}
          aria-invalid={barcode in problems || undefined}
          style={barcode in problems ? { borderColor: 'var(--mantine-color-red-6)' } : undefined}
        >
          <Group justify="space-between" wrap="nowrap">
            <Wrap>
              <Text ff="monospace">{barcode}</Text>
              {problems[barcode] && (
                <Text c="red" size="sm">
                  {problems[barcode]}
                </Text>
              )}
            </Wrap>
            <Button
              variant="default"
              style={{ flexShrink: 0 }}
              disabled={disabled}
              aria-label={`Remove ${barcode}`}
              onClick={() => {
                onChange(barcodes.filter((b) => b !== barcode));
                setAnswer(undefined);
              }}
            >
              Remove
            </Button>
          </Group>
        </Paper>
      ))}
      {rows.length < barcodes.length && (
        <Group>
          <Button variant="default" onClick={() => setAll(true)}>
            Show all {barcodes.length} units
          </Button>
        </Group>
      )}
    </Stack>
  );
}
