/**
 * Paging, sorting and problem-details types of the API conventions (architecture/api-conventions.md
 * sections 5 and 6). Shared by every list screen; per-resource types come from src/api/generated.
 */

export interface PageInfo {
  /** 0-based page number. */
  number: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

/** Response shape of every collection endpoint (Spring Data PagedModel). */
export interface PagedModel<T> {
  content: T[];
  page: PageInfo;
}

export type SortDirection = 'asc' | 'desc';

export interface SortState {
  field: string;
  direction: SortDirection;
}

/** Query parameters every collection endpoint accepts. `sort` is repeatable: `field,asc|desc`. */
export interface PageQuery {
  page: number;
  size: number;
  sort: string[];
}

export const DEFAULT_PAGE_SIZE = 20;
export const MAX_PAGE_SIZE = 100;
export const PAGE_SIZE_OPTIONS = [10, 20, 50, 100] as const;

export function toSortParam(sort: SortState): string {
  return `${sort.field},${sort.direction}`;
}

/** Parses `field,asc|desc`; returns undefined for anything malformed. */
export function parseSortParam(value: string | null | undefined): SortState | undefined {
  if (!value) return undefined;
  const [field, direction, ...rest] = value.split(',');
  if (!field || rest.length > 0) return undefined;
  if (direction !== 'asc' && direction !== 'desc') return undefined;
  return { field, direction };
}

export function clampPageSize(size: number): number {
  if (!Number.isFinite(size) || size < 1) return DEFAULT_PAGE_SIZE;
  return Math.min(Math.floor(size), MAX_PAGE_SIZE);
}

/** Maps the UI state (0-based page) to the API query parameters. */
export function toPageQuery(state: { page: number; size: number; sort: SortState }): PageQuery {
  return {
    page: Math.max(0, Math.floor(state.page)),
    size: clampPageSize(state.size),
    sort: [toSortParam(state.sort)],
  };
}
