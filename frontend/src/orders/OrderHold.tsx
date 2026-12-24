import { Alert, Button, Stack, Table, Text } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { ApiError } from '../api/problem';
import { errorMessage, messageForCode } from '../api/problemMessages';
import { codeOf, isUnconfirmed } from '../inbound/outcome';
import { formatDateTime } from '../products/labels';
import { useRetryReservation } from './api';
import { holdReasonLabel, shortageReasonLabel } from './labels';
import { CHANGED_MESSAGE } from './outcome';
import type { HoldShortage, Order } from './types';

/** The messages of a failed retry; `errors[]` name the short lines as `lines[i]` (UC-004 E2, E3). */
function retryErrors(error: unknown, order: Order): string[] {
  if (codeOf(error) === 'CONCURRENT_MODIFICATION') return [CHANGED_MESSAGE];
  const errors = error instanceof ApiError ? (error.problem?.errors ?? []) : [];
  const together =
    errors.length > 0 && errors.every((e) => e.code === 'NOT_IN_SINGLE_WAREHOUSE')
      ? messageForCode('NOT_IN_SINGLE_WAREHOUSE')
      : undefined;
  return [
    together ?? errorMessage(error),
    ...errors.map((e) => {
      const index = /^lines\[(\d+)\]/.exec(e.field)?.[1];
      const sku = index === undefined ? undefined : order.lines[Number(index)]?.sku;
      const text = e.code ? shortageReasonLabel(e.code) : 'Not possible';
      return `${sku ?? e.field}: ${text}${e.message ? ` (${e.message})` : ''}`;
    }),
  ];
}

function Shortages({ shortages }: { shortages: HoldShortage[] }) {
  return (
    <Table.ScrollContainer minWidth={480}>
      <Table aria-label="Missing products" withTableBorder>
        <Table.Thead>
          <Table.Tr>
            <Table.Th>SKU</Table.Th>
            <Table.Th>Requested</Table.Th>
            <Table.Th>Available in total</Table.Th>
            <Table.Th>Problem</Table.Th>
          </Table.Tr>
        </Table.Thead>
        <Table.Tbody>
          {shortages.map((s) => (
            <Table.Tr key={s.productId}>
              <Table.Td>{s.sku}</Table.Td>
              <Table.Td>{s.requested.toLocaleString('en-US')}</Table.Td>
              <Table.Td>{s.availableTotal.toLocaleString('en-US')}</Table.Td>
              <Table.Td>{shortageReasonLabel(s.reason)}</Table.Td>
            </Table.Tr>
          ))}
        </Table.Tbody>
      </Table>
    </Table.ScrollContainer>
  );
}

/** Why an order is on hold, and "Try again" (UC-FULFILLMENT-004). */
export function OrderHold({ order }: { order: Order }) {
  const retry = useRetryReservation(order.id);
  const onHold = order.status === 'ON_HOLD';

  const tryAgain = () =>
    retry.mutate(order.version, {
      onSuccess: (saved) =>
        notifications.show({ message: `${saved.orderNumber} was sent for reservation again.` }),
    });

  return (
    <>
      {retry.isError &&
        (onHold ? (
          <Alert
            color="red"
            role="alert"
            title={
              isUnconfirmed(retry.error)
                ? 'We could not confirm that the order was tried again'
                : 'The order was not tried again'
            }
          >
            <Stack gap="xs">
              {retryErrors(retry.error, order).map((message) => (
                <span key={message}>{message}</span>
              ))}
              {isUnconfirmed(retry.error) && <span>Check the order before you try again.</span>}
            </Stack>
          </Alert>
        ) : (
          <Alert color="blue" role="alert">
            This order is no longer on hold. There is nothing to try again.
          </Alert>
        ))}
      {onHold && (
        <section aria-label="On hold">
          <Alert color="orange" title="This order is on hold">
            <Stack align="flex-start">
              {order.holdReason && <Text size="sm">{holdReasonLabel(order.holdReason)}</Text>}
              <Text size="sm">
                {[
                  order.heldAt && `On hold since ${formatDateTime(order.heldAt)}.`,
                  order.reservationAttempts &&
                    `Reservation attempts: ${order.reservationAttempts}.`,
                ]
                  .filter(Boolean)
                  .join(' ')}
              </Text>
              {order.holdShortages && order.holdShortages.length > 0 && (
                <Shortages shortages={order.holdShortages} />
              )}
              <Text size="sm">Orders are not tried again automatically.</Text>
              <Button loading={retry.isPending} onClick={tryAgain}>
                Try again
              </Button>
            </Stack>
          </Alert>
        </section>
      )}
    </>
  );
}
