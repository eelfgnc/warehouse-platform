import { Alert, Anchor, Button, Group, Stack, Text, TextInput } from '@mantine/core';
import { useForm } from '@mantine/form';
import { notifications } from '@mantine/notifications';
import { useCallback, useEffect, useRef, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { codeOf, isUnconfirmed } from '../api/outcome';
import { ApiError } from '../api/problem';
import { useCurrentUser } from '../auth/useCurrentUser';
import { UnsavedChangesGuard } from '../components/UnsavedChangesGuard';
import { keepEnter, useIsMounted } from '../inbound/formHelpers';
import { PickLine } from './PickLine';
import {
  byLocation,
  emptyEntry,
  emptyPick,
  hasEntries,
  isComplete,
  isQuantity,
  isSerialized,
  lineName,
  pickProblem,
  pickValidation,
  quantityProblem,
  toPickInput,
  type PickProblem,
  type PickValues,
} from './pickValues';
import classes from './pick.module.css';
import { STAFF_ORDERS_PATH, isPickable } from './staffAccess';
import { usePickOrder } from './staffApi';
import type { PickAllocation, PickInput, StaffOrder } from './staffTypes';

const CHANGED =
  'The order was updated in the meantime, for example because the picking task was started. ' +
  'Everything you entered is kept: check it and confirm again.';

interface Attempt {
  input: PickInput;
  key: string;
}

/** What the last scan did. The number makes a repeated answer be announced again. */
interface ScanAnswer {
  number: number;
  refused: boolean;
  text: string;
}

function ShortPick({ order, detailPath }: { order: StaffOrder; detailPath: string }) {
  const manager = useCurrentUser()?.roles.includes('WAREHOUSE_MANAGER') ?? false;
  // UC-FULFILLMENT-003 BR-1: return-to-seller orders are never cancelled
  const cancellable = order.type === 'STANDARD';
  return (
    <Alert color="orange" title="Goods missing or damaged?">
      <Stack gap="xs">
        <span>
          There is no partial pick and no replacement unit. Do not confirm the pick.{' '}
          {cancellable
            ? manager
              ? 'Cancel the order, with "item not found" or "item damaged" as the reason.'
              : 'Tell a warehouse manager, who cancels the order.'
            : 'Tell a warehouse manager.'}
        </span>
        {cancellable && manager && (
          <Anchor component={Link} to={detailPath}>
            Open the order to cancel it
          </Anchor>
        )}
      </Stack>
    </Alert>
  );
}

function NotPickable({ order, detailPath }: { order: StaffOrder; detailPath: string }) {
  const text =
    order.status === 'CANCELLED'
      ? 'This order was cancelled. Nothing was picked: put what you took back to its location.'
      : ['PICKED', 'PACKED', 'SHIPPED'].includes(order.status)
        ? 'This order is already picked.'
        : 'This order cannot be picked now.';
  return (
    <Alert color="blue" role="alert" title="Nothing to pick">
      <Stack gap="xs" align="flex-start">
        <span>{text}</span>
        <Button component={Link} to={detailPath} variant="default">
          Open the order
        </Button>
      </Stack>
    </Alert>
  );
}

interface Props {
  /** As last read from the server: the version of a confirmation is taken from it. */
  order: StaffOrder;
}

export function PickForm({ order }: Props) {
  const navigate = useNavigate();
  const detailPath = `${STAFF_ORDERS_PATH}/${order.id}`;
  const pick = usePickOrder(order.id);
  const [problem, setProblem] = useState<PickProblem>();
  /** Sent without an answer that tells whether it was recorded. */
  const [unconfirmed, setUnconfirmed] = useState<Attempt>();
  const [answer, setAnswer] = useState<ScanAnswer>();
  const form = useForm<PickValues>({
    initialValues: emptyPick(order),
    validate: pickValidation(order.pickList),
  });
  // the loading state of the button alone does not stop a second tap
  const inFlight = useRef(false);
  const completed = useRef(false);
  const [saving, setSaving] = useState(false);
  const mounted = useIsMounted();
  const scanField = useRef<HTMLInputElement>(null);
  const formElement = useRef<HTMLFormElement>(null);

  const open = isPickable(order);
  const locked = saving || unconfirmed !== undefined || !open;
  const allocations = byLocation(order.pickList);
  const names = new Map(order.lines.map((line) => [line.productId, line.productName]));
  const serialized = allocations.some(isSerialized);
  const values = form.getValues();
  const entryOf = (id: string) => values.lines[id] ?? emptyEntry();
  const done = allocations.filter((a) => isComplete(a, entryOf(a.allocationId))).length;
  const toCheck = allocations
    .filter(
      (a) =>
        problem?.lines[a.allocationId] ||
        form.errors[`lines.${a.allocationId}.quantity`] ||
        form.errors[`lines.${a.allocationId}.barcodes`],
    )
    .map(lineName)
    .join(', ');

  const { getValues } = form;
  const hasChanges = useCallback(
    () => open && !completed.current && hasEntries(getValues()),
    [open, getValues],
  );

  // A scanner types wherever the focus is. After a tap beside the fields, or on a button, its
  // characters would be lost and its Enter would press that button.
  useEffect(() => {
    const redirect = (event: KeyboardEvent) => {
      const target = event.target as HTMLElement;
      if (event.key.length !== 1 || event.key === ' ') return;
      if (event.ctrlKey || event.metaKey || event.altKey) return;
      if (target.closest('input, textarea, select, [role="dialog"]')) return;
      scanField.current?.focus();
    };
    document.addEventListener('keydown', redirect);
    return () => document.removeEventListener('keydown', redirect);
  }, []);

  const clearProblem = (id: string) => {
    setProblem((current) => {
      if (!current?.lines[id]) return current;
      const lines = Object.fromEntries(Object.entries(current.lines).filter(([key]) => key !== id));
      return { ...current, lines };
    });
  };

  const tell = (refused: boolean, text: string) =>
    setAnswer((last) => ({ number: (last?.number ?? 0) + 1, refused, text }));

  const scanned = (raw: string) => {
    // BR-7: blanks around a barcode do not count, the case of letters does
    const barcode = raw.trim();
    if (!barcode) return;
    // the next scan must not be appended to this one, also not to a refused one
    form.setFieldValue('scan', '');
    form.clearFieldError('scan');
    if (locked || inFlight.current) {
      tell(true, `${barcode} was not taken: the pick cannot be changed right now.`);
      return;
    }
    const allocation = allocations.find((a) => a.units.some((u) => u.barcode === barcode));
    if (!allocation) {
      tell(
        true,
        `${barcode} is not a unit barcode of this pick list. Take only units whose barcode is listed.`,
      );
      return;
    }
    const id = allocation.allocationId;
    const { barcodes } = form.getValues().lines[id] ?? emptyEntry();
    if (barcodes.includes(barcode)) {
      tell(true, `${barcode} is already scanned.`);
      return;
    }
    form.setFieldValue(`lines.${id}`, { quantity: '', barcodes: [...barcodes, barcode] });
    form.clearFieldError(`lines.${id}.barcodes`);
    clearProblem(id);
    tell(
      false,
      `${barcode} taken: ${lineName(allocation)}, ${barcodes.length + 1} of ${allocation.quantity}.`,
    );
  };

  const setQuantity = (allocation: PickAllocation, quantity: string) => {
    const id = allocation.allocationId;
    form.setFieldValue(`lines.${id}.quantity`, quantity);
    form.clearFieldError(`lines.${id}.quantity`);
    clearProblem(id);
  };

  /** Moves on to the next quantity that is missing, else to where units are scanned. */
  const focusNext = (from: HTMLInputElement) => {
    const inputs = [
      ...(formElement.current?.querySelectorAll<HTMLInputElement>('input[data-pick-quantity]') ??
        []),
    ];
    const at = inputs.indexOf(from);
    const next = [...inputs.slice(at + 1), ...inputs.slice(0, at)].find((i) => i.value === '');
    (next ?? scanField.current)?.focus();
  };

  const quantityEntered = (allocation: PickAllocation, input: HTMLInputElement) => {
    const text = input.value.trim();
    if (!text) return;
    if (!isQuantity(text) && serialized) {
      // a unit scanned into a quantity field
      setQuantity(allocation, '');
      scanField.current?.focus();
      scanned(text);
      return;
    }
    const refused = quantityProblem(allocation, text);
    if (refused) {
      form.setFieldError(`lines.${allocation.allocationId}.quantity`, refused);
      input.select();
    } else {
      focusNext(input);
    }
  };

  const send = async (attempt: Attempt) => {
    if (inFlight.current || completed.current) return;
    inFlight.current = true;
    setSaving(true);
    setProblem(undefined);
    setAnswer(undefined);
    try {
      const result = await pick.mutateAsync(attempt);
      completed.current = true;
      notifications.show({ message: `${result.orderNumber} is picked.` });
      // whoever has left the page while it was saving stays where they are
      if (mounted.current) void navigate(detailPath, { replace: true });
    } catch (error) {
      const status = error instanceof ApiError ? error.httpStatus : undefined;
      // a refused sign-in or rate limit says nothing about the attempt before
      const unknown =
        isUnconfirmed(error) || (attempt === unconfirmed && (status === 401 || status === 429));
      setUnconfirmed(unknown ? attempt : undefined);
      setProblem(
        codeOf(error) === 'CONCURRENT_MODIFICATION'
          ? { lines: {}, messages: [CHANGED] }
          : pickProblem(error, attempt.input, order.pickList),
      );
    } finally {
      inFlight.current = false;
      setSaving(false);
    }
  };

  const confirm = (entered: PickValues) => {
    // every new submit is its own request, also with the same content as the one before
    void send({ input: toPickInput(entered, order), key: crypto.randomUUID() });
  };

  return (
    <form
      noValidate
      ref={formElement}
      onSubmit={(event) => {
        setProblem(undefined);
        form.onSubmit(confirm)(event);
      }}
      onKeyDown={keepEnter}
    >
      <UnsavedChangesGuard hasChanges={hasChanges} saving={saving} subject="this pick" />
      <Stack maw={960}>
        {!open && !saving && <NotPickable order={order} detailPath={detailPath} />}
        {open && <ShortPick order={order} detailPath={detailPath} />}

        {serialized && (
          <div className={classes.scanBar}>
            <Stack gap="xs">
              <TextInput
                label="Scan a unit barcode"
                autoComplete="off"
                autoCapitalize="off"
                spellCheck={false}
                autoFocus
                ref={scanField}
                maw={420}
                {...form.getInputProps('scan')}
                onKeyDown={(event) => {
                  if (event.key !== 'Enter') return;
                  event.preventDefault();
                  scanned(event.currentTarget.value);
                }}
              />
              {answer && (
                <Alert
                  key={answer.number}
                  color={answer.refused ? 'red' : 'green'}
                  role={answer.refused ? 'alert' : 'status'}
                  title={answer.refused ? 'Not taken' : undefined}
                >
                  <Text fw={answer.refused ? 700 : 500}>{answer.text}</Text>
                </Alert>
              )}
            </Stack>
          </div>
        )}

        {allocations.map((allocation, index) => {
          const id = allocation.allocationId;
          return (
            <PickLine
              key={id}
              allocation={allocation}
              productName={names.get(allocation.productId)}
              entry={entryOf(id)}
              error={form.errors[`lines.${id}.quantity`] ?? form.errors[`lines.${id}.barcodes`]}
              problems={problem?.lines[id]}
              disabled={locked}
              autoFocus={!serialized && index === 0}
              onQuantity={(quantity) => setQuantity(allocation, quantity)}
              onQuantityEnter={(input) => quantityEntered(allocation, input)}
              onRemove={(barcode) => {
                form.setFieldValue(
                  `lines.${id}.barcodes`,
                  entryOf(id).barcodes.filter((b) => b !== barcode),
                );
                clearProblem(id);
                setAnswer(undefined);
                scanField.current?.focus();
              }}
            />
          );
        })}

        {open && (
          <Text role="status">
            {done} of {allocations.length} {allocations.length === 1 ? 'line' : 'lines'} complete
          </Text>
        )}

        {/* next to the button, where the worker is looking */}
        {open && problem && (
          <Alert
            color="red"
            role="alert"
            title={
              unconfirmed
                ? 'We could not confirm that the pick was recorded'
                : 'The pick was not recorded'
            }
          >
            <Stack gap="xs">
              {problem.messages.map((message) => (
                <span key={message}>{message}</span>
              ))}
              {toCheck && <span>Check {toCheck}.</span>}
              {unconfirmed && <span>Sending it again does not record it twice.</span>}
            </Stack>
          </Alert>
        )}
        {!problem && (toCheck || form.errors.scan) && (
          <Alert color="red" role="alert" title="The pick is not complete">
            {toCheck ? `Check ${toCheck}.` : 'Check the scan field.'}
          </Alert>
        )}

        <Group>
          {unconfirmed && open ? (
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
            </>
          ) : (
            <Button type="submit" loading={saving} disabled={!open}>
              Confirm pick
            </Button>
          )}
          <Button component={Link} to={detailPath} variant="default">
            Back to the order
          </Button>
        </Group>
      </Stack>
    </form>
  );
}
