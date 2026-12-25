import { ApiError, parseProblem } from '../api/problem';
import type { ShipmentLine } from './types';

/** TL-12a: over all serialized lines of one shipment; the server checks it again. */
export const MAX_SHIPMENT_SERIALIZED_UNITS = 5_000;

export interface CountedLine {
  trackingMode: ShipmentLine['trackingMode'];
  /** As in a number field; anything that is no positive whole number does not count. */
  quantity: number | string;
}

/** The serialized units of all lines together; quantity lines do not count. */
export function serializedTotal(lines: readonly CountedLine[]): number {
  return lines.reduce((sum, line) => {
    const count = Number(line.quantity);
    return line.trackingMode === 'SERIALIZED' && Number.isInteger(count) && count > 0
      ? sum + count
      : sum;
  }, 0);
}

const LIMIT = MAX_SHIPMENT_SERIALIZED_UNITS.toLocaleString('en-US');

// The total is left out when it is within the limit here: the server may know a product as
// serialized that this screen does not.

/** For the seller. */
export function splitShipmentMessage(total: number): string {
  const current =
    total > MAX_SHIPMENT_SERIALIZED_UNITS ? `; this one has ${total.toLocaleString('en-US')}` : '';
  return `A shipment can hold at most ${LIMIT} serialized units in total${current}. Split it into several shipments.`;
}

/** For the warehouse, which cannot split a shipment. */
export function receiptLimitMessage(total: number): string {
  const current =
    total > MAX_SHIPMENT_SERIALIZED_UNITS
      ? `; your counts add up to ${total.toLocaleString('en-US')}`
      : '';
  return `A shipment can hold at most ${LIMIT} serialized units in total${current}. This receipt cannot be recorded like this, and the shipment cannot be split here. Inform a manager.`;
}

/** Whether the server refused because of the total: there `TOO_MANY_UNITS` is on `lines`. */
export function isTotalRefusal(error: unknown): boolean {
  const problem = error instanceof ApiError ? error.problem : parseProblem(error);
  return !!problem?.errors?.some((e) => e.field === 'lines' && e.code === 'TOO_MANY_UNITS');
}
