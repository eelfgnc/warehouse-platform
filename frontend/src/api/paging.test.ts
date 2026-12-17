import { clampPageSize, parseSortParam, toPageQuery, toSortParam } from './paging';

describe('paging and sort parameter mapping', () => {
  it('formats sort as field,direction', () => {
    expect(toSortParam({ field: 'createdAt', direction: 'desc' })).toBe('createdAt,desc');
  });

  it('parses valid sort and rejects malformed values', () => {
    expect(parseSortParam('sku,asc')).toEqual({ field: 'sku', direction: 'asc' });
    expect(parseSortParam('sku')).toBeUndefined();
    expect(parseSortParam('sku,up')).toBeUndefined();
    expect(parseSortParam('a,asc,b')).toBeUndefined();
    expect(parseSortParam(null)).toBeUndefined();
  });

  it('clamps page size to 1..100 with default 20', () => {
    expect(clampPageSize(500)).toBe(100);
    expect(clampPageSize(0)).toBe(20);
    expect(clampPageSize(Number.NaN)).toBe(20);
    expect(clampPageSize(50.7)).toBe(50);
  });

  it('builds the API query with a 0-based page', () => {
    expect(toPageQuery({ page: 2, size: 50, sort: { field: 'name', direction: 'asc' } })).toEqual({
      page: 2,
      size: 50,
      sort: ['name,asc'],
    });
    expect(toPageQuery({ page: -3, size: 20, sort: { field: 'a', direction: 'desc' } }).page).toBe(
      0,
    );
  });
});
