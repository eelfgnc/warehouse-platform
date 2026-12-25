import { describe, expect, it } from 'vitest';
import { ApiError } from '../api/problem';
import {
  isTotalRefusal,
  receiptLimitMessage,
  serializedTotal,
  splitShipmentMessage,
} from './serializedUnits';

describe('serialized units of a shipment (TL-12a)', () => {
  it('adds up the serialized lines only and skips what is no count', () => {
    expect(
      serializedTotal([
        { trackingMode: 'SERIALIZED', quantity: 2000 },
        { trackingMode: 'SERIALIZED', quantity: '3000' },
        { trackingMode: 'QUANTITY', quantity: 100_000 },
        { trackingMode: 'SERIALIZED', quantity: '' },
        { trackingMode: 'SERIALIZED', quantity: 1.5 },
        { trackingMode: 'SERIALIZED', quantity: -1 },
      ]),
    ).toBe(5000);
  });

  it('names the total only when it is over the limit here', () => {
    expect(splitShipmentMessage(5001)).toMatch(/at most 5,000 .*this one has 5,001\. Split/);
    expect(splitShipmentMessage(4000)).not.toContain('4,000');
    expect(receiptLimitMessage(5001)).toMatch(/add up to 5,001\..*Inform a manager\./);
    expect(receiptLimitMessage(0)).not.toContain('add up');
  });

  it('knows the refusal of the total from the one of a line', () => {
    const refusal = (field: string) =>
      new ApiError({ status: 422, errors: [{ field, code: 'TOO_MANY_UNITS', message: 'm' }] }, 422);
    expect(isTotalRefusal(refusal('lines'))).toBe(true);
    expect(isTotalRefusal(refusal('lines[0].expectedQuantity'))).toBe(false);
    expect(isTotalRefusal(new TypeError('offline'))).toBe(false);
  });
});
