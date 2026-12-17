import { act, renderHook } from '@testing-library/react';
import type { ReactNode } from 'react';
import { MemoryRouter, useLocation } from 'react-router-dom';
import { dateFilter, multiFilter, singleFilter, useListState } from './useListState';

const STATUSES = ['NEW', 'DONE'] as const;
const options = {
  defaultSort: { field: 'createdAt', direction: 'desc' as const },
  allowedSortFields: ['createdAt', 'sku'],
  filters: {
    status: multiFilter(STATUSES),
    kind: singleFilter(['A', 'B'] as const),
    q: singleFilter(),
    createdFrom: dateFilter('start'),
    createdTo: dateFilter('end-exclusive'),
    day: dateFilter(),
  },
};

function setup(url: string, opts = options) {
  const wrapper = ({ children }: { children: ReactNode }) => (
    <MemoryRouter initialEntries={[url]}>{children}</MemoryRouter>
  );
  return renderHook(() => ({ list: useListState(opts), search: useLocation().search }), {
    wrapper,
  });
}

// What openapi-typescript generates for a collection endpoint: `query` must be assignable to it
// without casts (checked by `npm run typecheck`).
interface GeneratedListQuery {
  page?: number;
  size?: number;
  sort?: string[];
  status?: ('NEW' | 'DONE')[];
  kind?: 'A' | 'B';
  q?: string;
  createdFrom?: string;
  createdTo?: string;
}

describe('useListState', () => {
  it('produces a query assignable to the generated API query type', () => {
    const { result } = setup('/?status=NEW&q=x');
    const apiQuery: GeneratedListQuery = result.current.list.query;
    expect(apiQuery.status).toEqual(['NEW']);
    expect(apiQuery.q).toBe('x');
  });

  it('uses defaults for an empty URL', () => {
    const { result } = setup('/');
    expect(result.current.list.query).toEqual({ page: 0, size: 20, sort: ['createdAt,desc'] });
  });

  it('reads page (1-based in the URL), size, sort and filters from the URL', () => {
    const { result } = setup('/?page=3&size=50&sort=sku,asc&status=NEW&status=DONE&q=x&kind=B');
    expect(result.current.list.query).toEqual({
      page: 2,
      size: 50,
      sort: ['sku,asc'],
      status: ['NEW', 'DONE'],
      q: 'x',
      kind: 'B',
    });
  });

  it('ignores invalid or disallowed values, and drops unknown enum values and bad dates', () => {
    const { result } = setup(
      '/?page=-4&size=9999&sort=secret,asc&status=NEW&status=BOGUS&kind=Z&day=2026-02-30',
    );
    const { list } = result.current;
    expect(list.page).toBe(0);
    expect(list.size).toBe(100);
    expect(list.sort).toEqual(options.defaultSort);
    expect(list.filters).toEqual({ status: ['NEW'] });
  });

  it('falls back to the configured default size for an invalid size', () => {
    const { result } = setup('/?size=abc', { ...options, defaultSize: 50 } as typeof options);
    expect(result.current.list.size).toBe(50);
  });

  it('puts picked dates into the query as instants for instant filters, and as is otherwise', () => {
    const { result } = setup('/?createdFrom=2026-03-10&createdTo=2026-03-31&day=2026-03-05');
    const { query } = result.current.list;
    expect(new Date(query.createdFrom as string).getDate()).toBe(10);
    expect(new Date(query.createdTo as string).getDate()).toBe(1); // exclusive: 1 April 00:00
    expect(new Date(query.createdTo as string).getMonth()).toBe(3);
    expect(query.day).toBe('2026-03-05');
    expect(result.current.list.filters.createdFrom).toBe('2026-03-10');
  });

  it('writes several filters in one navigation and resets the page', () => {
    const { result } = setup('/?page=4');
    act(() =>
      result.current.list.setFilters({ createdFrom: '2026-03-10', createdTo: '2026-03-12' }),
    );
    expect(result.current.search).toBe('?createdFrom=2026-03-10&createdTo=2026-03-12');
    act(() => result.current.list.setFilters({ status: ['NEW', 'DONE'], createdFrom: undefined }));
    expect(result.current.search).toBe('?createdTo=2026-03-12&status=NEW&status=DONE');
    act(() => result.current.list.resetFilters());
    expect(result.current.search).toBe('');
  });

  it('writes page, size and sort of a table state change together', () => {
    const { result } = setup('/');
    act(() =>
      result.current.list.tableProps.onStateChange({
        page: 2,
        size: 50,
        sort: { field: 'sku', direction: 'asc' },
      }),
    );
    expect(new URLSearchParams(result.current.search).toString()).toBe(
      'page=3&size=50&sort=sku%2Casc',
    );
    expect(result.current.list.tableProps.state).toEqual({
      page: 2,
      size: 50,
      sort: { field: 'sku', direction: 'asc' },
    });
    act(() =>
      result.current.list.tableProps.onStateChange({
        page: 0,
        size: 20,
        sort: options.defaultSort,
      }),
    );
    expect(result.current.search).toBe('');
  });
});
