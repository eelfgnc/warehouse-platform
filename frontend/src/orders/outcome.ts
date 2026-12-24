import { ApiError } from '../api/problem';
import { errorMessage, messageForCode } from '../api/problemMessages';
import { shortageReasonLabel } from './labels';

/** Replaces the general text, which blames someone else: it may be the seller's own earlier attempt. */
export const CHANGED_MESSAGE =
  'This order was changed in the meantime, possibly by an earlier attempt of yours. Check it before you try again.';

export const STALE_MESSAGE =
  'This order was changed in the meantime. Close this dialog and check it before you try again.';

/** `lines[i].quantity` -> i */
export function lineIndex(field: string): number | undefined {
  const index = /^lines\[(\d+)\]/.exec(field)?.[1];
  return index === undefined ? undefined : Number(index);
}

/**
 * The messages of a refused order or retry: what happened, then one entry per `errors[]` line,
 * named by the SKU of that line (UC-FULFILLMENT-001 E10, UC-004 E2, E3).
 */
export function lineMessages(
  error: unknown,
  skuAt: (index: number) => string | undefined,
): string[] {
  const errors = error instanceof ApiError ? (error.problem?.errors ?? []) : [];
  const together =
    errors.length > 0 && errors.every((e) => e.code === 'NOT_IN_SINGLE_WAREHOUSE')
      ? messageForCode('NOT_IN_SINGLE_WAREHOUSE')
      : undefined;
  return [
    together ?? errorMessage(error),
    ...errors.map((e) => {
      const index = lineIndex(e.field);
      const sku = index === undefined ? undefined : skuAt(index);
      const text = e.code ? shortageReasonLabel(e.code) : 'Not possible';
      return `${sku ?? e.field}: ${text}${e.message ? ` (${e.message})` : ''}`;
    }),
  ];
}
