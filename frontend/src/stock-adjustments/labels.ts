import { count } from '../stock-moves/moveValues';
import type { Reason } from './types';

export const REASON_LABELS: Record<Reason, string> = {
  COUNT_CORRECTION: 'Count correction',
  LOST: 'Lost',
  FOUND: 'Found',
  DAMAGED: 'Damaged',
};
export const REASONS = Object.keys(REASON_LABELS) as Reason[];

export const REASON_HELP: Record<Reason, string> = {
  COUNT_CORRECTION: 'A count differs from the record. Stock goes up or down.',
  LOST: 'Goods are missing. Stock goes down.',
  FOUND: 'Missing goods turned up. Stock goes up.',
  DAMAGED: 'Goods are damaged. Stock goes down and into quarantine.',
};

/** A signed change in words, so that an increase and a decrease cannot be mistaken. */
export const changeText = (delta: number): string =>
  delta > 0 ? `+${count(delta)} added` : `−${count(-delta)} removed`;
