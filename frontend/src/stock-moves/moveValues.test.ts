import { describe, expect, it } from 'vitest';
import { ApiError } from '../api/problem';
import type { StaffStockItem } from '../stock/staffTypes';
import {
  emptyMove,
  hasEntries,
  moveProblem,
  moveValidation,
  quantityProblem,
  toMoveInput,
} from './moveValues';

const STOCK: StaffStockItem = {
  stockItemId: 'si-1',
  productId: 'p-1',
  sellerId: 's-1',
  trackingMode: 'QUANTITY',
  warehouseId: 'w-1',
  locationId: 'from',
  onHand: 10,
  reserved: 3,
  available: 7,
};
const target = { id: 'to', code: 'B-02' };

describe('quantityProblem', () => {
  it('allows what is available, and explains on hand and reserved', () => {
    expect(quantityProblem('7', STOCK)).toBeUndefined();
    expect(quantityProblem(' 1 ', STOCK)).toBeUndefined();
    expect(quantityProblem('', STOCK)).toBe('Enter how many to move');
    for (const text of ['0', '-1', '1.5', 'IU0001']) {
      expect(quantityProblem(text, STOCK)).toBe('Enter a whole number of 1 or more');
    }
    expect(quantityProblem('8', STOCK)).toBe('Only 7 can be moved: 3 are reserved for orders');
    expect(quantityProblem('11', STOCK)).toBe('Only 10 are at this location');
    const much = { ...STOCK, onHand: 200_000, reserved: 0, available: 200_000 };
    expect(quantityProblem('100001', much)).toBe('At most 100,000 can be moved at once');
  });
});

describe('moveValidation and toMoveInput', () => {
  it('needs a target other than the source', () => {
    const validate = moveValidation(STOCK);
    expect(validate({ ...emptyMove(), quantity: '1' }).target).toMatch(/target location/);
    const same = { ...emptyMove(), quantity: '1', target: { id: 'from', code: 'A-01' } };
    expect(validate(same).target).toMatch(/another location than the source/);
    expect(validate({ ...emptyMove(), quantity: '1', target })).toEqual({});
  });

  it('sends a quantity or barcodes, and a note only if there is one', () => {
    const entered = { ...emptyMove(), target, quantity: '4', barcodes: ['U1'], note: '  ' };
    expect(toMoveInput(entered, STOCK)).toEqual({
      productId: 'p-1',
      fromLocationId: 'from',
      toLocationId: 'to',
      quantity: 4,
    });
    const serialized = { ...STOCK, trackingMode: 'SERIALIZED' as const };
    expect(toMoveInput({ ...entered, note: ' why ' }, serialized)).toEqual({
      productId: 'p-1',
      fromLocationId: 'from',
      toLocationId: 'to',
      unitBarcodes: ['U1'],
      note: 'why',
    });
    expect(moveValidation(serialized)({ ...emptyMove(), target }).scan).toMatch(/Scan the units/);
    expect(moveValidation(serialized)({ ...entered, scan: 'U2' }).scan).toMatch(/Press Enter/);
  });

  it('counts anything entered as unsaved', () => {
    expect(hasEntries(emptyMove())).toBe(false);
    for (const change of [{ target }, { quantity: '1' }, { barcodes: ['U1'] }, { note: 'x' }]) {
      expect(hasEntries({ ...emptyMove(), ...change })).toBe(true);
    }
  });
});

describe('moveProblem', () => {
  const sent = { productId: 'p-1', fromLocationId: 'from', toLocationId: 'to' };
  const refused = (code: string, errors?: { field: string; code?: string; message?: string }[]) =>
    new ApiError({ status: 422, code, errors }, 422);

  it('puts field errors at their fields', () => {
    const problem = moveProblem(
      refused('VALIDATION_FAILED', [
        { field: 'toLocationId', message: 'must differ' },
        { field: 'quantity', message: 'is required' },
        { field: 'Idempotency-Key', message: 'is required' },
      ]),
      sent,
    );
    expect(problem.fields).toEqual({ target: 'must differ', quantity: 'is required' });
    expect(problem.messages).toEqual(['Idempotency-Key: is required']);
  });

  it('marks the row by the barcode that was sent at that index', () => {
    const problem = moveProblem(
      refused('UNKNOWN_UNIT_BARCODE', [
        { field: 'unitBarcodes[1]', code: 'UNKNOWN_UNIT_BARCODE', message: 'x' },
      ]),
      { ...sent, unitBarcodes: ['U1', 'U2'] },
    );
    expect(Object.keys(problem.rows)).toEqual(['U2']);
    expect(problem.messages[0]).toMatch(/remove the marked barcodes/);
  });

  it('explains the refusals in plain words', () => {
    expect(moveProblem(refused('NEGATIVE_STOCK_NOT_ALLOWED'), sent).messages[0]).toMatch(
      /no longer holds that many/,
    );
    expect(moveProblem(refused('RESERVED_STOCK_PROTECTED'), sent).messages[0]).toMatch(
      /reserved for orders/,
    );
    expect(moveProblem(new TypeError('offline'), sent).messages[0]).toMatch(/reach the server/);
  });
});
