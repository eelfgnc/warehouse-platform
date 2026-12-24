import { describe, expect, it } from 'vitest';
import { checkSymbol, encodeCode128, PATTERNS, toModules } from './code128';

const widths = (pattern: string) => Array.from(pattern, Number);
const sum = (numbers: number[]) => numbers.reduce((a, b) => a + b, 0);

describe('Code 128 symbol table', () => {
  it('has 106 distinct characters of 11 modules with an even number of bar modules, and the stop', () => {
    expect(PATTERNS).toHaveLength(107);
    expect(new Set(PATTERNS).size).toBe(107);
    for (const pattern of PATTERNS.slice(0, 106)) {
      expect(pattern).toMatch(/^[1-4]{6}$/);
      expect(sum(widths(pattern))).toBe(11);
      expect(sum(widths(pattern).filter((_, i) => i % 2 === 0)) % 2).toBe(0);
    }
    expect(PATTERNS[106]).toBe('2331112');
  });

  it.each([
    [0, '11011001100'],
    [1, '11001101100'],
    [33, '10100011000'],
    [99, '10111011110'],
    [100, '10111101110'],
    [103, '11010000100'],
    [104, '11010010000'],
    [105, '11010011100'],
    [106, '1100011101011'],
  ])('draws value %i as published', (value, modules) => {
    expect(toModules([value])).toBe(modules);
  });

  it('equals, character by character, the table of the independent decoder ZXing', async () => {
    // SHA-256 of the comma-joined widths of Code128Reader.CODE_PATTERNS in @zxing/library 0.21.3.
    const bytes = new TextEncoder().encode(PATTERNS.join(','));
    const digest = await crypto.subtle.digest('SHA-256', bytes);
    const hex = Array.from(new Uint8Array(digest), (b) => b.toString(16).padStart(2, '0'));

    expect(hex.join('')).toBe('e7c485b7f79b124f215d4e34973742632bd63edace80b79bcae8c605f9f4cdab');
  });
});

describe('Code 128 encoding', () => {
  it('computes the check symbol of the published example "PJJ123C" (start A)', () => {
    expect(checkSymbol([103, 48, 42, 42, 17, 18, 19, 35])).toBe(54);
  });

  it('encodes a unit barcode with set B for the prefix and set C for the ten digits', () => {
    expect(encodeCode128('IU0000012345')).toEqual([104, 41, 53, 99, 0, 0, 1, 23, 45, 45, 106]);
  });

  it.each([
    ['PJJ123C', [104, 48, 42, 42, 17, 18, 19, 35]],
    ['AB12345', [104, 33, 34, 17, 99, 23, 45]],
    ['A123456B', [104, 33, 99, 12, 34, 56, 100, 34]],
    ['A12345B', [104, 33, 17, 18, 19, 20, 21, 34]],
    ['12', [105, 12]],
    ['123', [104, 17, 18, 19]],
    ['12345', [105, 12, 34, 100, 21]],
  ])('chooses the code sets for %s', (text, data) => {
    expect(encodeCode128(text)).toEqual([...data, checkSymbol(data), 106]);
  });

  it.each(['', 'İU0000012345', 'IU00000123\n45', 'IU-é'])('refuses %j', (text) => {
    expect(encodeCode128(text)).toBeNull();
  });

  it('needs 123 modules for a unit barcode', () => {
    const modules = toModules(encodeCode128('IU0000012345') ?? []);

    expect(modules).toHaveLength(123);
    expect(modules.startsWith('11010010000')).toBe(true);
    expect(modules.endsWith('1100011101011')).toBe(true);
  });
});
