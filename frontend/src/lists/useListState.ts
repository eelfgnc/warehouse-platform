import { useCallback, useMemo } from 'react';
import { useSearchParams } from 'react-router-dom';
import {
  clampPageSize,
  DEFAULT_PAGE_SIZE,
  MAX_PAGE_SIZE,
  parseSortParam,
  toPageQuery,
  toSortParam,
  type PageQuery,
  type SortState,
} from '../api/paging';
import type { TableState } from '../components/DataTable';
import { isIsoDate, toInstant, type InstantBound } from './dateRange';

/** One value (`q=abc`, `status=A`); with `values`, anything else in the URL is dropped. */
export interface SingleFilter<V extends string> {
  kind: 'single';
  values?: readonly V[];
}
/** Repeatable value, OR semantics (`status=A&status=B`, api-conventions section 6). */
export interface MultiFilter<V extends string> {
  kind: 'multi';
  values?: readonly V[];
}
/**
 * Calendar date picked in the UI (`YYYY-MM-DD` in the URL and in `filters`). With `instant` the
 * `query` carries the ISO instant of that date in the user's time zone (`createdFrom` / `createdTo`);
 * without it the date goes to the API as is (filters on dates, e.g. absence periods).
 */
export interface DateFilter {
  kind: 'date';
  instant?: InstantBound;
}
export type FilterDef = SingleFilter<string> | MultiFilter<string> | DateFilter;
export type FilterDefs = Record<string, FilterDef>;

export const singleFilter = <V extends string = string>(
  values?: readonly V[],
): SingleFilter<V> => ({
  kind: 'single',
  values,
});
export const multiFilter = <V extends string = string>(values?: readonly V[]): MultiFilter<V> => ({
  kind: 'multi',
  values,
});
export const dateFilter = (instant?: InstantBound): DateFilter => ({ kind: 'date', instant });

type FilterValue<F> =
  F extends MultiFilter<infer V> ? V[] : F extends SingleFilter<infer V> ? V : string;
/** Value types per filter: the same shape is used for `filters`, `setFilters` and the API `query`. */
export type FilterValues<D extends FilterDefs> = { [K in keyof D]?: FilterValue<D[K]> };

export interface ListStateOptions<D extends FilterDefs> {
  /** Natural order of the list (TL-13: `createdAt desc` unless the use case says otherwise). */
  defaultSort: SortState;
  /** Sort fields the endpoint allows; a different `sort` in the URL is ignored. */
  allowedSortFields?: readonly string[];
  defaultSize?: number;
  /** The filters of the list. Define it as a module constant (it is not compared by value). */
  filters?: D;
}

export interface ListState<D extends FilterDefs> {
  /** 0-based like the API. */
  page: number;
  size: number;
  sort: SortState;
  /** Filter values as shown in the UI (dates are `YYYY-MM-DD`); unset filters are undefined. */
  filters: FilterValues<D>;
  /** Ready for the `params.query` of the API client; typed from the filter definitions. */
  query: PageQuery & FilterValues<D>;
  /** Spread onto `DataTable`: `<DataTable {...list.tableProps} ... />`. */
  tableProps: { state: TableState; onStateChange: (state: TableState) => void };
  /**
   * Changes any number of filters in ONE navigation and resets to the first page. Filters not
   * mentioned keep their value; `undefined` or an empty array clears a filter.
   */
  setFilters: (values: FilterValues<D>) => void;
  resetFilters: () => void;
}

function readFilter(def: FilterDef, all: string[]): string | string[] | undefined {
  const raw = all.filter((v) => v !== '');
  const allowed = (v: string) => def.kind === 'date' || !def.values || def.values.includes(v);
  if (def.kind === 'multi') {
    const kept = raw.filter(allowed);
    return kept.length > 0 ? kept : undefined;
  }
  const first = raw[0];
  if (first === undefined) return undefined;
  if (def.kind === 'date') return isIsoDate(first) ? first : undefined;
  return allowed(first) ? first : undefined;
}

/**
 * List state kept in the URL so a list can be bookmarked and survives reload and back navigation.
 * URL format: `?page=2&size=50&sort=createdAt,desc&status=A&status=B` where `page` is 1-based for
 * humans and converted to the 0-based API page. Values equal to the defaults are left out.
 * Every change is one atomic navigation, so several values can be written together.
 */
export function useListState<D extends FilterDefs = Record<never, never>>(
  options: ListStateOptions<D>,
): ListState<D> {
  const { defaultSort, allowedSortFields } = options;
  const defs = useMemo(() => options.filters ?? ({} as D), [options.filters]);
  const defaultSize = options.defaultSize ?? DEFAULT_PAGE_SIZE;
  const [params, setParams] = useSearchParams();

  const pageParam = Number.parseInt(params.get('page') ?? '', 10);
  const page = Number.isFinite(pageParam) && pageParam >= 1 ? pageParam - 1 : 0;
  const sizeParam = Number(params.get('size'));
  const size =
    Number.isInteger(sizeParam) && sizeParam >= 1
      ? Math.min(sizeParam, MAX_PAGE_SIZE)
      : defaultSize;
  const sortParam = params.get('sort');
  const sort = useMemo(() => {
    const parsed = parseSortParam(sortParam);
    return parsed && (!allowedSortFields || allowedSortFields.includes(parsed.field))
      ? parsed
      : defaultSort;
  }, [sortParam, allowedSortFields, defaultSort]);

  const parsedFilters: Record<string, string | string[] | undefined> = {};
  for (const [key, def] of Object.entries(defs)) {
    parsedFilters[key] = readFilter(def, params.getAll(key));
  }
  const filterSignature = JSON.stringify(parsedFilters);
  const filters = useMemo(
    () => JSON.parse(filterSignature) as FilterValues<D>,
    // The signature is the value of the filters; `params` changes identity on every navigation.
    [filterSignature],
  );

  const navigate = useCallback(
    (mutate: (next: URLSearchParams) => void) => {
      setParams(
        (prev) => {
          const next = new URLSearchParams(prev);
          mutate(next);
          return next;
        },
        { replace: true },
      );
    },
    [setParams],
  );

  const onStateChange = useCallback(
    (state: TableState) =>
      navigate((n) => {
        if (state.page <= 0) n.delete('page');
        else n.set('page', String(Math.floor(state.page) + 1));
        const nextSize = clampPageSize(state.size);
        if (nextSize === defaultSize) n.delete('size');
        else n.set('size', String(nextSize));
        if (toSortParam(state.sort) === toSortParam(defaultSort)) n.delete('sort');
        else n.set('sort', toSortParam(state.sort));
      }),
    [navigate, defaultSize, defaultSort],
  );

  const setFilters = useCallback(
    (values: FilterValues<D>) =>
      navigate((n) => {
        n.delete('page');
        for (const [key, value] of Object.entries(values) as [
          string,
          string | string[] | undefined,
        ][]) {
          if (!(key in defs)) continue;
          n.delete(key);
          for (const v of value === undefined ? [] : Array.isArray(value) ? value : [value]) {
            if (v !== '') n.append(key, v);
          }
        }
      }),
    [navigate, defs],
  );

  const resetFilters = useCallback(
    () =>
      navigate((n) => {
        n.delete('page');
        for (const key of Object.keys(defs)) n.delete(key);
      }),
    [navigate, defs],
  );

  const query = useMemo(() => {
    const q: Record<string, unknown> = { ...toPageQuery({ page, size, sort }) };
    for (const [key, def] of Object.entries(defs)) {
      const value = (filters as Record<string, string | string[] | undefined>)[key];
      if (value === undefined) continue;
      q[key] =
        def.kind === 'date' && def.instant && typeof value === 'string'
          ? toInstant(value, def.instant)
          : value;
    }
    return q as PageQuery & FilterValues<D>;
  }, [page, size, sort, filters, defs]);

  const tableProps = useMemo(
    () => ({ state: { page, size, sort }, onStateChange }),
    [page, size, sort, onStateChange],
  );

  return { page, size, sort, filters, query, tableProps, setFilters, resetFilters };
}
