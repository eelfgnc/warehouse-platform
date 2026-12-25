import { Alert, Badge, Button, Group, Paper, Stack, Text, TextInput } from '@mantine/core';
import { useState, type KeyboardEvent, type ReactNode } from 'react';
import { isComplete, isSerialized, lineName, type LineEntry } from './pickValues';
import { ProductBarcode } from './StaffPickList';
import type { PickAllocation } from './staffTypes';
import classes from './pick.module.css';

/** How many units are listed before "Show all". */
const SHOWN = 20;

interface Props {
  allocation: PickAllocation;
  productName: string | undefined;
  entry: LineEntry;
  /** Client validation of this line. */
  error: ReactNode;
  /** What the server refused about this line. */
  problems: string[] | undefined;
  disabled: boolean;
  autoFocus: boolean;
  onQuantity: (quantity: string) => void;
  /** Enter in the quantity field, also sent by a scanner. */
  onQuantityEnter: (input: HTMLInputElement) => void;
  onRemove: (barcode: string) => void;
}

/** One line of the pick list: where to go, what to take and what was taken. */
export function PickLine({
  allocation,
  productName,
  entry,
  error,
  problems,
  disabled,
  autoFocus,
  onQuantity,
  onQuantityEnter,
  onRemove,
}: Props) {
  const [showAll, setShowAll] = useState(false);
  const name = lineName(allocation);
  const required = allocation.quantity.toLocaleString('en-US');
  const done = isComplete(allocation, entry);
  const failed = Boolean(problems?.length || error);
  const scanned = new Set(entry.barcodes);
  // newest first, then what is still to be found
  const units = [
    ...[...entry.barcodes].reverse().map((barcode) => ({
      barcode,
      unit: allocation.units.find((u) => u.barcode === barcode),
      taken: true,
    })),
    ...allocation.units
      .filter((u) => !scanned.has(u.barcode))
      .map((unit) => ({ barcode: unit.barcode, unit, taken: false })),
  ];
  const listed = showAll ? units : units.slice(0, SHOWN);

  const enter = (event: KeyboardEvent<HTMLInputElement>) => {
    if (event.key !== 'Enter') return;
    event.preventDefault();
    onQuantityEnter(event.currentTarget);
  };

  return (
    <Paper
      withBorder
      p="md"
      role="group"
      aria-label={name}
      aria-invalid={failed || undefined}
      className={failed ? classes.failed : undefined}
    >
      <Stack gap="sm">
        <Group justify="space-between" align="flex-start">
          <div>
            <Text fw={700} size="xl">
              {allocation.locationCode}
            </Text>
            <Text fw={500}>{allocation.sku}</Text>
            <Text size="sm">{productName}</Text>
            <Text size="sm">
              Product barcode: <ProductBarcode productId={allocation.productId} />
            </Text>
          </div>
          <Stack gap="xs" align="flex-end">
            <Text fw={700} size="xl">
              Take {required}
            </Text>
            {done && !failed && (
              <Badge color="green" size="lg">
                Complete
              </Badge>
            )}
          </Stack>
        </Group>

        {problems && (
          <Alert color="red" role="alert" title="Check this line">
            <Stack gap="xs">
              {problems.map((problem) => (
                <span key={problem}>{problem}</span>
              ))}
            </Stack>
          </Alert>
        )}

        {isSerialized(allocation) ? (
          <Stack gap="xs">
            <Text>
              {entry.barcodes.length.toLocaleString('en-US')} of {required} units scanned
            </Text>
            {error && (
              <Text c="red" role="alert">
                {error}
              </Text>
            )}
            <Group gap="xs">
              {listed.map(({ barcode, unit, taken }) => {
                const label = unit?.manufacturerSerial
                  ? `${barcode} (serial ${unit.manufacturerSerial})`
                  : barcode;
                return taken ? (
                  <Button
                    key={barcode}
                    color="green"
                    disabled={disabled}
                    aria-label={`Remove ${barcode}`}
                    rightSection="×"
                    onClick={() => onRemove(barcode)}
                  >
                    ✓ {label}
                  </Button>
                ) : (
                  <Text key={barcode} ff="monospace" className={classes.open}>
                    {label}
                  </Text>
                );
              })}
            </Group>
            {!showAll && units.length > SHOWN && (
              <Group>
                <Button variant="default" onClick={() => setShowAll(true)}>
                  Show all {units.length.toLocaleString('en-US')} units
                </Button>
              </Group>
            )}
          </Stack>
        ) : (
          <Group align="flex-start">
            <TextInput
              aria-label={`Quantity taken for ${name}`}
              placeholder="Quantity taken"
              inputMode="numeric"
              autoComplete="off"
              w={200}
              data-pick-quantity=""
              autoFocus={autoFocus}
              disabled={disabled}
              value={entry.quantity}
              error={error}
              onChange={(event) => onQuantity(event.currentTarget.value)}
              onKeyDown={enter}
            />
            <Button
              variant="default"
              disabled={disabled}
              aria-label={`Took all ${required} for ${name}`}
              onClick={() => onQuantity(String(allocation.quantity))}
            >
              Took all {required}
            </Button>
          </Group>
        )}
      </Stack>
    </Paper>
  );
}
