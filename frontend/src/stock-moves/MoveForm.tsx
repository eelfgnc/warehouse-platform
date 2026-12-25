import { Alert, Button, Fieldset, Group, Stack, Textarea, TextInput } from '@mantine/core';
import { useForm } from '@mantine/form';
import { notifications } from '@mantine/notifications';
import { useCallback, useEffect, useRef, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { codeOf, isUnconfirmed } from '../api/outcome';
import { ApiError } from '../api/problem';
import { UnsavedChangesGuard } from '../components/UnsavedChangesGuard';
import { keepEnter, useIsMounted } from '../inbound/formHelpers';
import { useReloadLocations } from '../locations/api';
import type { StaffStockItem } from '../stock/staffTypes';
import { useCreateStockMove, useReloadStock, useReservedBarcodes } from './api';
import { BarcodeList } from './BarcodeList';
import {
  count,
  emptyMove,
  hasEntries,
  MAX_NOTE,
  MAX_QUANTITY,
  moveProblem,
  moveValidation,
  toMoveInput,
  type MoveProblem,
  type MoveValues,
} from './moveValues';
import { MOVES_PATH } from './paths';
import { TargetLocationField } from './TargetLocationField';
import type { MoveInput } from './types';

interface Attempt {
  input: MoveInput;
  key: string;
}

/** `stock` is the source as last read from the server. */
export function MoveForm({ stock }: { stock: StaffStockItem }) {
  const navigate = useNavigate();
  const create = useCreateStockMove();
  const reloadStock = useReloadStock();
  const reloadLocations = useReloadLocations();
  const reservedBarcodes = useReservedBarcodes();
  const [problem, setProblem] = useState<MoveProblem>();
  /** Sent without an answer that tells whether the stock was moved. */
  const [unconfirmed, setUnconfirmed] = useState<Attempt>();
  const form = useForm<MoveValues>({
    initialValues: emptyMove(),
    validate: moveValidation(stock),
  });
  // the loading state of the button alone does not stop a second tap
  const inFlight = useRef(false);
  const completed = useRef(false);
  const [saving, setSaving] = useState(false);
  const mounted = useIsMounted();
  const targetField = useRef<HTMLInputElement>(null);
  const scanField = useRef<HTMLInputElement>(null);
  const quantityField = useRef<HTMLInputElement>(null);

  const serialized = stock.trackingMode === 'SERIALIZED';
  const locked = saving || unconfirmed !== undefined;
  const values = form.getValues();
  const { getValues } = form;
  const hasChanges = useCallback(() => !completed.current && hasEntries(getValues()), [getValues]);

  // A scanner types wherever the focus is. After a tap beside the fields, or on a button, its
  // characters would be lost and its Enter would press that button.
  useEffect(() => {
    const redirect = (event: KeyboardEvent) => {
      const target = event.target as HTMLElement;
      if (event.key.length !== 1 || event.key === ' ') return;
      if (event.ctrlKey || event.metaKey || event.altKey) return;
      if (target.closest('input, textarea, select, [role="dialog"]')) return;
      (targetField.current ?? scanField.current)?.focus();
    };
    document.addEventListener('keydown', redirect);
    return () => document.removeEventListener('keydown', redirect);
  }, []);

  // the field that had the focus is gone with the choice of the target: go on to what moves
  const targetId = values.target?.id;
  useEffect(() => {
    if (targetId) (scanField.current ?? quantityField.current)?.focus();
  }, [targetId]);

  const change = <K extends keyof MoveValues>(field: K, value: MoveValues[K]) => {
    form.setFieldValue(field, value as never);
    form.clearFieldError(field);
  };

  const markReserved = async (input: MoveInput) => {
    try {
      const reserved = await reservedBarcodes(input.productId, input.fromLocationId);
      const rows = Object.fromEntries(
        (input.unitBarcodes ?? [])
          .filter((barcode) => reserved.has(barcode))
          .map((barcode) => [barcode, 'Reserved for an order: it cannot be moved']),
      );
      if (mounted.current) setProblem((current) => current && { ...current, rows });
    } catch {
      // the message about reserved stock is shown all the same
    }
  };

  const send = async (attempt: Attempt) => {
    if (inFlight.current || completed.current) return;
    inFlight.current = true;
    setSaving(true);
    setProblem(undefined);
    try {
      const move = await create.mutateAsync(attempt);
      completed.current = true;
      reloadStock();
      notifications.show({
        message: `${count(move.quantity)} of ${move.sku} moved to ${move.toLocationCode ?? 'the target'}.`,
      });
      // whoever has left the page while it was saving stays where they are
      if (mounted.current) void navigate(`${MOVES_PATH}/${move.moveId}`, { replace: true });
    } catch (error) {
      const status = error instanceof ApiError ? error.httpStatus : undefined;
      // a refused sign-in or rate limit says nothing about the attempt before
      const unknown =
        isUnconfirmed(error) || (attempt === unconfirmed && (status === 401 || status === 429));
      setUnconfirmed(unknown ? attempt : undefined);
      setProblem(moveProblem(error, attempt.input));
      // someone else may have changed what the location holds
      reloadStock();
      if (codeOf(error) === 'INVALID_LOCATION') {
        form.setFieldValue('target', null);
        reloadLocations();
      }
      if (codeOf(error) === 'RESERVED_STOCK_PROTECTED' && attempt.input.unitBarcodes) {
        void markReserved(attempt.input);
      }
    } finally {
      inFlight.current = false;
      setSaving(false);
    }
  };

  const move = (entered: MoveValues) => {
    // every new submit is its own move, also with the same content as the one before
    void send({ input: toMoveInput(entered, stock), key: crypto.randomUUID() });
  };

  const incomplete = Object.values(form.errors).some(Boolean);

  return (
    <form
      noValidate
      onSubmit={(event) => {
        setProblem(undefined);
        form.onSubmit(move)(event);
      }}
      onKeyDown={keepEnter}
    >
      <UnsavedChangesGuard hasChanges={hasChanges} saving={saving} subject="this move" />
      <Stack>
        {/* what is typed during a save would be lost; an unconfirmed attempt is sent unchanged */}
        <Fieldset variant="unstyled" disabled={locked} miw={0}>
          <Stack>
            <TargetLocationField
              warehouseId={stock.warehouseId}
              sourceId={stock.locationId}
              value={values.target}
              inputRef={targetField}
              error={form.errors.target ?? problem?.fields.target}
              onChange={(target) => {
                change('target', target);
                setProblem(undefined);
              }}
            />
            {serialized ? (
              <BarcodeList
                barcodes={values.barcodes}
                problems={problem?.rows ?? {}}
                scan={values.scan}
                error={form.errors.scan ?? problem?.fields.scan}
                disabled={locked}
                inputRef={scanField}
                onScanText={(text) => change('scan', text)}
                onChange={(barcodes) => change('barcodes', barcodes)}
              />
            ) : (
              <Group align="flex-end">
                <TextInput
                  ref={quantityField}
                  label="Quantity to move"
                  inputMode="numeric"
                  autoComplete="off"
                  w={220}
                  value={values.quantity}
                  error={form.errors.quantity ?? problem?.fields.quantity}
                  errorProps={{ role: 'alert' }}
                  onChange={(e) => {
                    change('quantity', e.currentTarget.value);
                    setProblem(undefined);
                  }}
                />
                {stock.available > 0 && (
                  <Button
                    variant="default"
                    onClick={() =>
                      change('quantity', String(Math.min(stock.available, MAX_QUANTITY)))
                    }
                  >
                    All available ({count(Math.min(stock.available, MAX_QUANTITY))})
                  </Button>
                )}
              </Group>
            )}
            <Textarea
              label="Note (optional)"
              description="For staff only. The seller never sees it."
              maxLength={MAX_NOTE}
              autosize
              minRows={2}
              {...form.getInputProps('note')}
              error={form.errors.note ?? problem?.fields.note}
            />
          </Stack>
        </Fieldset>

        {/* next to the button, where the worker is looking */}
        {problem && (
          <Alert
            color="red"
            role="alert"
            title={
              unconfirmed
                ? 'We could not confirm that the stock was moved'
                : 'The stock was not moved'
            }
          >
            <Stack gap="xs">
              {problem.messages.map((message) => (
                <span key={message}>{message}</span>
              ))}
              {unconfirmed && (
                <span>
                  Sending it again does not move the stock twice. Before you change your entries,
                  check the history of moves.
                </span>
              )}
            </Stack>
          </Alert>
        )}
        {!problem && incomplete && (
          <Alert color="red" role="alert" title="The move is not complete">
            Check the marked fields.
          </Alert>
        )}

        <Group>
          {unconfirmed ? (
            <>
              <Button loading={saving} onClick={() => void send(unconfirmed)}>
                Send again
              </Button>
              <Button
                variant="default"
                disabled={saving}
                onClick={() => {
                  setUnconfirmed(undefined);
                  setProblem(undefined);
                }}
              >
                Change my entries
              </Button>
              <Button
                component={Link}
                to={`${MOVES_PATH}?productId=${stock.productId}`}
                variant="default"
              >
                Check the history
              </Button>
            </>
          ) : (
            <Button type="submit" loading={saving}>
              Move stock
            </Button>
          )}
        </Group>
      </Stack>
    </form>
  );
}
