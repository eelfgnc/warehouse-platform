import { Alert, Button, Stack } from '@mantine/core';
import type { ReactNode } from 'react';
import {
  DataTable as MantineDataTable,
  type DataTableColumn,
  type DataTableSortStatus,
} from 'mantine-datatable';
import { useTouchMode } from '../auth/areaPath';
import {
  PAGE_SIZE_OPTIONS,
  type PagedModel,
  type SortDirection,
  type SortState,
} from '../api/paging';
import { errorCorrelationId, errorMessage } from '../api/problemMessages';
import classes from './DataTable.module.css';
import { EmptyState } from './EmptyState';
import { ErrorState } from './ErrorState';
import { LoadingState } from './LoadingState';

export type { DataTableColumn };

// mantine-datatable sizes the selection column from a numeric checkbox size (named sizes top out
// at 36 px). Mantine's Checkbox accepts a number at runtime, but its typings only list strings.
const TOUCH_CHECKBOX_SIZE = 44 as unknown as string;

/** The list state the table displays and changes: 0-based page like the API. */
export interface TableState {
  page: number;
  size: number;
  sort: SortState;
}

export interface RowSelection<T> {
  selected: T[];
  onChange: (records: T[]) => void;
}

export interface DataTableProps<T> {
  /**
   * `accessor` is the API sort field of a sortable column unless `sortKey` is set (e.g. accessor
   * `status.label` with `sortKey: 'status'`).
   */
  columns: DataTableColumn<T>[];
  /** Row key: a field name or function; defaults to `id` (e.g. `productId` for stock summaries). */
  idAccessor?: (keyof T & string) | ((record: T) => string);
  /** Server response of the current page; undefined while the first load is running or failed. */
  data: PagedModel<T> | undefined;
  state: TableState;
  onStateChange: (state: TableState) => void;
  isLoading?: boolean;
  /** True while a refetch (e.g. page change) runs and `data` still holds the previous page. */
  isFetching?: boolean;
  error?: unknown;
  onRetry?: () => void;
  emptyTitle?: string;
  emptyDescription?: string;
  /** Shown in the empty state, e.g. a "Create product" button. */
  emptyAction?: ReactNode;
  /** Makes rows clickable (list to detail navigation). */
  onRowClick?: (record: T) => void;
  /** Optional row selection (e.g. batch actions). */
  selection?: RowSelection<T>;
  /** Accessible name of the table. */
  label: string;
}

const sortField = <T,>(column: DataTableColumn<T>): string =>
  column.sortKey ?? String(column.accessor);

/** The column that sorts by the given API field (its `sortKey`, else its accessor). */
function toSortStatus<T>(columns: DataTableColumn<T>[], sort: SortState): DataTableSortStatus<T> {
  const column = columns.find((c) => sortField(c) === sort.field);
  return {
    columnAccessor: column ? String(column.accessor) : sort.field,
    direction: sort.direction,
  };
}

/**
 * The single list table of the app (ADR-0016): a thin wrapper on mantine-datatable that maps
 * its 1-based page / sort status to the 0-based `page`, `size` and `sort` of the API conventions
 * and renders the shared loading, error and empty states.
 */
export function DataTable<T>({
  columns,
  idAccessor,
  data,
  state,
  onStateChange,
  isLoading = false,
  isFetching = false,
  error,
  onRetry,
  emptyTitle = 'Nothing found',
  emptyDescription,
  emptyAction,
  onRowClick,
  selection,
  label,
}: DataTableProps<T>) {
  const touch = useTouchMode();

  const failed = error !== undefined && error !== null;
  const errorText = failed
    ? (() => {
        const id = errorCorrelationId(error);
        return id ? `${errorMessage(error)} (Reference: ${id})` : errorMessage(error);
      })()
    : undefined;
  if (errorText !== undefined && !data) return <ErrorState message={errorText} onRetry={onRetry} />;
  if (isLoading || !data) return <LoadingState />;
  if (data.page.totalElements === 0 && !failed) {
    return <EmptyState title={emptyTitle} description={emptyDescription} action={emptyAction} />;
  }

  const selectionProps = selection
    ? {
        selectedRecords: selection.selected,
        onSelectedRecordsChange: selection.onChange,
        // Unlabeled checkboxes must be 44 px in warehouse areas (ADR-0016). An explicit size wins
        // over the `lg` default that the warehouse theme sets on every Checkbox.
        selectionCheckboxProps: touch ? { size: TOUCH_CHECKBOX_SIZE } : {},
        allRecordsSelectionCheckboxProps: {
          'aria-label': 'Select all rows on this page',
          ...(touch ? { size: TOUCH_CHECKBOX_SIZE } : {}),
        },
      }
    : {};

  return (
    <Stack gap="xs" aria-label={label} role="region">
      {errorText !== undefined && (
        <Alert color="red" title="Could not refresh the list" role="alert">
          {errorText}
          {onRetry && (
            <Button mt="xs" variant="default" onClick={onRetry}>
              Try again
            </Button>
          )}
        </Alert>
      )}
      <MantineDataTable<T>
        className={touch ? classes.touch : undefined}
        withTableBorder
        striped
        highlightOnHover
        minHeight={150}
        columns={columns}
        idAccessor={idAccessor}
        onRowClick={onRowClick ? ({ record }) => onRowClick(record) : undefined}
        records={data.content}
        fetching={isFetching}
        totalRecords={data.page.totalElements}
        page={state.page + 1}
        onPageChange={(page) => onStateChange({ ...state, page: page - 1 })}
        recordsPerPage={state.size}
        paginationSize={touch ? 'xl' : 'sm'}
        recordsPerPageOptions={[...PAGE_SIZE_OPTIONS]}
        onRecordsPerPageChange={(size) => onStateChange({ ...state, size, page: 0 })}
        sortStatus={toSortStatus<T>(columns, state.sort)}
        onSortStatusChange={(s) =>
          onStateChange({
            ...state,
            page: 0,
            sort: {
              field: sortField(
                columns.find((c) => String(c.accessor) === String(s.columnAccessor)) ?? {
                  accessor: String(s.columnAccessor),
                },
              ),
              direction: s.direction as SortDirection,
            },
          })
        }
        {...selectionProps}
      />
    </Stack>
  );
}
