import { useEffect, useRef, type KeyboardEvent } from 'react';
import type { StaffShipmentLine } from './types';

/** The lines that have a message, for a summary next to the button: the form can be long. */
export function linesToCheck(
  errors: Record<string, unknown>,
  lines: readonly StaffShipmentLine[],
): string {
  const indexes = new Set(
    Object.keys(errors)
      .filter((key) => errors[key])
      .map((key) => /^lines\.(\d+)\./.exec(key)?.[1])
      .filter((index) => index !== undefined),
  );
  return lines
    .filter((_, index) => indexes.has(String(index)))
    .map((line) => `line ${line.lineNo} (${line.sku})`)
    .join(', ');
}

/** Enter (also sent by barcode scanners) in a field must not submit the form. */
export function keepEnter(event: KeyboardEvent<HTMLFormElement>) {
  if (event.key === 'Enter' && event.target instanceof HTMLInputElement) event.preventDefault();
}

/** Whether the screen is still shown when a request comes back. */
export function useIsMounted() {
  const mounted = useRef(false);
  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
    };
  }, []);
  return mounted;
}
