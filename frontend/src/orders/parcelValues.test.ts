import { describe, expect, it } from 'vitest';
import {
  differsFrom,
  emptyParcel,
  measureHint,
  parcelText,
  parseMeasure,
  toPackInput,
  type ParcelValues,
} from './parcelValues';

const typed: ParcelValues = {
  ...emptyParcel(),
  weightGrams: '1,005',
  lengthMm: ' 30.5 ',
  widthMm: '.5',
  heightMm: '300,0',
};

describe('parcel measures (UC-FULFILLMENT-011 BR-2)', () => {
  it.each<[string, Parameters<typeof parseMeasure>[2], number]>([
    // 1.005 * 1000 is 1004.9999999999999 in floating point
    ['1.005', 'kg', 1005],
    ['1,005', 'kg', 1005],
    ['1,000', 'kg', 1000],
    ['2.5000', 'kg', 2500],
    ['0.001', 'kg', 1],
    ['1000', 'kg', 1_000_000],
    ['12.', 'kg', 12_000],
    ['750', 'g', 750],
  ])('reads the weight %s %s as %i g', (text, unit, value) => {
    expect(parseMeasure(text, 'weightGrams', unit)).toEqual({ value });
  });

  it.each<[string, Parameters<typeof parseMeasure>[2], string]>([
    ['', 'kg', 'Enter the weight'],
    ['0', 'kg', 'Must be more than 0'],
    ['0,000', 'kg', 'Must be more than 0'],
    ['1.0005', 'kg', 'At most 3 decimals in kg'],
    ['1,000.5', 'kg', 'without spaces or thousands separators'],
    ['1 000', 'g', 'without spaces or thousands separators'],
    // the detail writes 1,000 g: it must not become 1 g
    ['1,000', 'g', 'Enter whole grams'],
    ['1.0', 'g', 'Enter whole grams'],
    ['-1', 'kg', 'Enter a number'],
    ['1e3', 'g', 'Enter a number'],
    ['.', 'kg', 'Enter a number'],
    ['1000.001', 'kg', 'At most 1,000 kg'],
    ['1000001', 'g', 'At most 1,000,000 g'],
    ['9'.repeat(400), 'g', 'At most 1,000,000 g'],
  ])('refuses the weight "%s" %s', (text, unit, problem) => {
    expect(parseMeasure(text, 'weightGrams', unit)).toEqual({
      problem: expect.stringContaining(problem) as string,
    });
  });

  it('limits each side to 3,000 mm', () => {
    expect(parseMeasure('300', 'lengthMm', 'cm')).toEqual({ value: 3000 });
    expect(parseMeasure('300.1', 'widthMm', 'cm')).toEqual({ problem: 'At most 300 cm' });
    expect(parseMeasure('3001', 'heightMm', 'mm')).toEqual({ problem: 'At most 3,000 mm' });
    expect(parseMeasure('1.25', 'heightMm', 'cm')).toEqual({ problem: 'At most 1 decimal in cm' });
    expect(parseMeasure('1.5', 'heightMm', 'mm')).toEqual({
      problem: 'Enter whole millimetres, without comma or point',
    });
  });

  it('sends grams and millimetres, without photos', () => {
    expect(toPackInput(typed, 7)).toStrictEqual({
      version: 7,
      weightGrams: 1005,
      lengthMm: 305,
      widthMm: 5,
      heightMm: 3000,
    });
  });

  it('says under a field what will be recorded', () => {
    expect(measureHint(typed, 'weightGrams')).toBe('= 1,005 g');
    expect(measureHint(typed, 'lengthMm')).toBe('= 305 mm');
    expect(measureHint(emptyParcel(), 'weightGrams')).toBe('At most 1,000 kg');
  });

  it('compares what was typed with what is recorded', () => {
    const parcel = { weightGrams: 1005, lengthMm: 305, widthMm: 5, heightMm: 3000 };
    expect(parcelText(parcel)).toBe('1,005 g, 305 x 5 x 3,000 mm');
    expect(differsFrom(typed, { ...parcel, attachmentIds: [] })).toBe(false);
    expect(differsFrom(typed, { ...parcel, widthMm: 6, attachmentIds: [] })).toBe(true);
  });
});
