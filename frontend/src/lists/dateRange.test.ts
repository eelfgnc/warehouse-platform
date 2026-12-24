import { isIsoDate, isValidDateRange, toInstant, nextDate } from './dateRange';

describe('date range', () => {
  it('validates bounds', () => {
    expect(isValidDateRange({})).toBe(true);
    expect(isValidDateRange({ from: '2026-01-01', to: '2026-01-01' })).toBe(true);
    expect(isValidDateRange({ from: '2026-02-01', to: '2026-01-01' })).toBe(false);
    expect(isValidDateRange({ from: 'x' })).toBe(false);
  });

  it('accepts only real calendar dates', () => {
    expect(isIsoDate('2026-02-28')).toBe(true);
    expect(isIsoDate('2026-02-30')).toBe(false);
    expect(isIsoDate('2026-2-3')).toBe(false);
  });

  it('turns picked dates into instants: start of from, start of the day after to', () => {
    // Compared in local time so the test holds in any time zone.
    const from = new Date(toInstant('2026-03-10', 'start'));
    expect([from.getFullYear(), from.getMonth(), from.getDate(), from.getHours()]).toEqual([
      2026, 2, 10, 0,
    ]);
    const to = new Date(toInstant('2026-03-31', 'end-exclusive'));
    expect([to.getFullYear(), to.getMonth(), to.getDate(), to.getHours()]).toEqual([2026, 3, 1, 0]);
  });
});

describe('nextDate', () => {
  it('crosses month and year ends and stops after the last date', () => {
    expect(nextDate('2026-12-31')).toBe('2027-01-01');
    expect(nextDate('2028-02-28')).toBe('2028-02-29');
    expect(nextDate('9999-12-31')).toBeUndefined();
  });
});
