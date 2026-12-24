import { Button, Group, Stack, Text, TextInput } from '@mantine/core';
import type { UseFormReturnType } from '@mantine/form';
import { useState } from 'react';
import { openBarcodes, type PutAwayValues } from './putAwayValues';
import type { StaffShipmentLine } from './types';

/** How many scanned units are listed before "Show all". */
const SHOWN = 20;

interface Props {
  form: UseFormReturnType<PutAwayValues>;
  line: StaffShipmentLine;
  lineIndex: number;
  rowIndex: number;
  /** What the row is called, e.g. "location 2 of line 1". */
  name: string;
}

/** The units of a serialized product that are placed at one location, entered by barcode. */
export function PutAwayBarcodes({ form, line, lineIndex, rowIndex, name }: Props) {
  const [showAll, setShowAll] = useState(false);
  const rows = form.getValues().lines[lineIndex]?.rows ?? [];
  const row = rows[rowIndex];
  if (!row) return null;
  const path = `lines.${lineIndex}.rows.${rowIndex}`;
  const newest = [...row.barcodes].reverse();
  const listed = showAll ? newest : newest.slice(0, SHOWN);

  const refusal = (barcode: string) => {
    if (rows.some((other) => other.barcodes.includes(barcode))) {
      return `${barcode} is already entered`;
    }
    if (!openBarcodes(line).has(barcode)) {
      return `${barcode} is not a unit of this line that still has to be put away`;
    }
    return undefined;
  };

  const add = () => {
    const barcode = row.scan.trim();
    if (!barcode) return;
    const refused = refusal(barcode);
    if (!refused) form.setFieldValue(`${path}.barcodes`, [...row.barcodes, barcode]);
    // the next scan must not be appended to this one, also not to a refused one
    form.setFieldValue(`${path}.scan`, '');
    if (refused) form.setFieldError(`${path}.scan`, refused);
    else form.clearFieldError(`${path}.scan`);
  };

  const input = form.getInputProps(`${path}.scan`);
  return (
    <Stack gap="xs">
      <Group align="flex-start">
        <TextInput
          aria-label={`Unit barcode for ${name}`}
          placeholder="Scan a unit barcode"
          autoComplete="off"
          w={300}
          {...input}
          onKeyDown={(event) => {
            if (event.key !== 'Enter') return;
            event.preventDefault();
            add();
          }}
        />
        <Button variant="default" onClick={add} aria-label={`Add unit to ${name}`}>
          Add
        </Button>
      </Group>
      <Text>
        {row.barcodes.length === 1
          ? '1 unit entered'
          : `${row.barcodes.length.toLocaleString('en-US')} units entered`}
      </Text>
      {form.errors[`${path}.barcodes`] && (
        <Text c="red" role="alert">
          {form.errors[`${path}.barcodes`]}
        </Text>
      )}
      {listed.length > 0 && (
        <Group gap="xs">
          {listed.map((barcode) => (
            <Button
              key={barcode}
              variant="light"
              color="gray"
              aria-label={`Remove ${barcode}`}
              rightSection="×"
              onClick={() => {
                form.setFieldValue(
                  `${path}.barcodes`,
                  row.barcodes.filter((other) => other !== barcode),
                );
                form.clearFieldError(`${path}.barcodes`);
              }}
            >
              {barcode}
            </Button>
          ))}
        </Group>
      )}
      {!showAll && newest.length > SHOWN && (
        <Button variant="default" onClick={() => setShowAll(true)}>
          Show all {newest.length.toLocaleString('en-US')} units
        </Button>
      )}
    </Stack>
  );
}
