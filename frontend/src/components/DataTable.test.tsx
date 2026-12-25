import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useState } from 'react';
import { Route, Routes } from 'react-router-dom';
import { ApiError } from '../api/problem';
import type { PagedModel } from '../api/paging';
import { WarehouseTheme } from '../pages/WarehouseTheme';
import { renderWithProviders } from '../test/render';
import { DataTable, type DataTableColumn, type TableState } from './DataTable';
import classes from './DataTable.module.css';

interface Row {
  id: string;
  sku: string;
}

const columns: DataTableColumn<Row>[] = [{ accessor: 'sku', title: 'SKU', sortable: true }];

function pageOf(rows: Row[], number = 0, size = 20, total = rows.length): PagedModel<Row> {
  return {
    content: rows,
    page: { number, size, totalElements: total, totalPages: Math.ceil(total / size) },
  };
}

const state: TableState = { page: 0, size: 20, sort: { field: 'sku', direction: 'asc' } };

describe('DataTable', () => {
  it('shows the loading state', () => {
    renderWithProviders(
      <DataTable
        label="Products"
        columns={columns}
        data={undefined}
        state={state}
        onStateChange={vi.fn()}
        isLoading
      />,
    );
    expect(screen.getByRole('status')).toBeInTheDocument();
  });

  it('shows a friendly error with correlation id and retries', async () => {
    const onRetry = vi.fn();
    renderWithProviders(
      <DataTable
        label="Products"
        columns={columns}
        data={undefined}
        state={state}
        onStateChange={vi.fn()}
        error={new ApiError({ code: 'SERVICE_UNAVAILABLE', correlationId: 'corr-1' }, 503)}
        onRetry={onRetry}
      />,
    );
    expect(screen.getByRole('alert')).toHaveTextContent('temporarily unavailable');
    expect(screen.getByRole('alert')).toHaveTextContent('corr-1');
    await userEvent.click(screen.getByRole('button', { name: 'Try again' }));
    expect(onRetry).toHaveBeenCalled();
  });

  it('shows the empty state', () => {
    renderWithProviders(
      <DataTable
        label="Products"
        columns={columns}
        data={pageOf([])}
        state={state}
        onStateChange={vi.fn()}
        emptyTitle="No products yet"
      />,
    );
    expect(screen.getByText('No products yet')).toBeInTheDocument();
  });

  it('renders rows and maps page, page size and sort changes to a 0-based API state', async () => {
    const onStateChange = vi.fn();
    renderWithProviders(
      <DataTable
        label="Products"
        columns={columns}
        data={pageOf([{ id: '1', sku: 'ABC-1' }], 0, 20, 95)}
        state={state}
        onStateChange={onStateChange}
      />,
    );
    expect(screen.getByText('ABC-1')).toBeInTheDocument();

    await userEvent.click(screen.getByRole('button', { name: /next page/i }));
    expect(onStateChange).toHaveBeenLastCalledWith({ ...state, page: 1 });

    await userEvent.click(screen.getByText('SKU'));
    expect(onStateChange).toHaveBeenLastCalledWith({
      ...state,
      page: 0,
      sort: { field: 'sku', direction: 'desc' },
    });
  });

  function Selectable() {
    const [selected, setSelected] = useState<Row[]>([]);
    const table = (
      <>
        <DataTable
          label="Products"
          columns={columns}
          data={pageOf([
            { id: '1', sku: 'ABC-1' },
            { id: '2', sku: 'ABC-2' },
          ])}
          state={state}
          onStateChange={vi.fn()}
          selection={{ selected, onChange: setSelected }}
        />
        <output data-testid="count">{selected.length}</output>
      </>
    );
    // Mounted like the real app: /warehouse/... gets the warehouse theme (Checkbox size lg).
    return (
      <Routes>
        <Route element={<WarehouseTheme />}>
          <Route path="/warehouse/*" element={table} />
        </Route>
        <Route path="*" element={table} />
      </Routes>
    );
  }

  it('supports row selection', async () => {
    renderWithProviders(<Selectable />, ['/seller/products']);
    await userEvent.click(screen.getByRole('checkbox', { name: 'Select all rows on this page' }));
    expect(screen.getByTestId('count')).toHaveTextContent('2');
  });

  const sizeOf = (el: Element | null) =>
    (el as HTMLElement | null)?.style.getPropertyValue('--checkbox-size');
  const rootOf = (el: HTMLElement) => el.closest('.mantine-Checkbox-root');

  it('makes row and header selection checkboxes and the pager 44 px in warehouse areas', () => {
    renderWithProviders(<Selectable />, ['/warehouse/tasks']);
    // 44 px = 2.75rem. The effective value is checked, not a class name: the warehouse theme sets
    // Checkbox size lg, which an inline style would otherwise override.
    for (const box of screen.getAllByRole('checkbox')) {
      expect(sizeOf(rootOf(box))).toContain('2.75rem');
    }
    const pager = screen.getByRole('region').querySelector('.mantine-datatable-pagination');
    expect(pager?.querySelector('.mantine-Pagination-root')).toHaveAttribute('data-size', 'xl');
    const pageSize = within(pager as HTMLElement).getByRole('button', { name: '20' });
    expect(pageSize.style.height).toContain('2.75rem');
  });

  it('keeps default sizes outside warehouse areas, also for /warehouse-foo', () => {
    for (const path of ['/seller/products', '/warehouse-foo/tasks']) {
      const { unmount } = renderWithProviders(<Selectable />, [path]);
      for (const box of screen.getAllByRole('checkbox')) {
        expect(sizeOf(rootOf(box)) ?? '').not.toContain('2.75rem');
      }
      const pager = screen.getByRole('region').querySelector('.mantine-datatable-pagination');
      expect(pager?.querySelector('.mantine-Pagination-root')).toHaveAttribute('data-size', 'sm');
      unmount();
    }
  });

  interface StockRow {
    productId: string;
    sku: string;
  }
  const stockPage: PagedModel<StockRow> = {
    content: [{ productId: 'p-1', sku: 'ONE' }],
    page: { number: 0, size: 20, totalElements: 1, totalPages: 1 },
  };

  it('marks only warehouse tables for 44 px sort headers, rows and row links', () => {
    for (const [path, marked] of [
      ['/warehouse/products', true],
      ['/seller/products', false],
    ] as const) {
      const { container, unmount } = renderWithProviders(
        <DataTable
          label="Products"
          columns={columns}
          data={pageOf([{ id: '1', sku: 'A-1' }])}
          state={state}
          onStateChange={vi.fn()}
        />,
        [path],
      );
      // the sizes themselves are in DataTable.module.css and were measured in a browser
      expect(container.getElementsByClassName(classes.touch ?? '')).toHaveLength(marked ? 1 : 0);
      unmount();
    }
  });

  it('keys rows by idAccessor', async () => {
    const onRowClick = vi.fn();
    renderWithProviders(
      <DataTable<StockRow>
        label="Stock"
        idAccessor="productId"
        columns={[{ accessor: 'sku' }]}
        data={stockPage}
        state={state}
        onStateChange={vi.fn()}
        onRowClick={onRowClick}
        selection={{ selected: [], onChange: vi.fn() }}
      />,
    );
    expect(screen.getByRole('checkbox', { name: /Select record/ })).toBeInTheDocument();
    await userEvent.click(screen.getByText('ONE'));
    expect(onRowClick).toHaveBeenCalledWith({ productId: 'p-1', sku: 'ONE' });
  });

  it('sorts by the sortKey of a column and shows the active sort on that column', async () => {
    const onStateChange = vi.fn();
    renderWithProviders(
      <DataTable
        label="Products"
        columns={[
          { accessor: 'category.name', title: 'Category', sortable: true, sortKey: 'category' },
        ]}
        data={pageOf([{ id: '1', category: { name: 'x' } }] as never)}
        state={{ ...state, sort: { field: 'category', direction: 'asc' } }}
        onStateChange={onStateChange}
      />,
    );
    expect(screen.getByText('Category').closest('th')).toHaveAttribute('aria-sort', 'ascending');
    await userEvent.click(screen.getByText('Category'));
    expect(onStateChange).toHaveBeenLastCalledWith({
      ...state,
      page: 0,
      sort: { field: 'category', direction: 'desc' },
    });
  });

  it('shows the requested page at once, before the response arrives', () => {
    renderWithProviders(
      <DataTable
        label="Products"
        columns={columns}
        data={pageOf([{ id: '1', sku: 'ABC-1' }], 0, 20, 95)}
        state={{ ...state, page: 2 }}
        onStateChange={vi.fn()}
        isFetching
      />,
    );
    expect(screen.getByRole('button', { name: '3' })).toHaveAttribute('data-active', 'true');
  });

  it('shows the action of the empty state', () => {
    renderWithProviders(
      <DataTable
        label="Products"
        columns={columns}
        data={pageOf([])}
        state={state}
        onStateChange={vi.fn()}
        emptyAction={<button type="button">Create product</button>}
      />,
    );
    expect(screen.getByRole('button', { name: 'Create product' })).toBeInTheDocument();
  });

  it('keeps the loaded rows and shows the error above them when a refetch fails', async () => {
    const onRetry = vi.fn();
    renderWithProviders(
      <DataTable
        label="Products"
        columns={columns}
        data={pageOf([{ id: '1', sku: 'ABC-1' }])}
        state={state}
        onStateChange={vi.fn()}
        error={new ApiError({ code: 'SERVICE_UNAVAILABLE' }, 503)}
        onRetry={onRetry}
      />,
    );
    expect(screen.getByText('ABC-1')).toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent('temporarily unavailable');
    await userEvent.click(screen.getByRole('button', { name: 'Try again' }));
    expect(onRetry).toHaveBeenCalled();
  });
});
