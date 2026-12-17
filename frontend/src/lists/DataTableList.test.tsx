import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { QueryClient, QueryClientProvider, useQuery } from '@tanstack/react-query';
import { useLocation } from 'react-router-dom';
import type { PagedModel } from '../api/paging';
import { DataTable } from '../components/DataTable';
import { renderWithProviders } from '../test/render';
import { DateRangeFilter } from './DateRangeFilter';
import { dateFilter, multiFilter, useListState } from './useListState';

interface Product {
  id: string;
  sku: string;
}

// Same wiring as the sample in frontend/README.md: DataTable + useListState + DateRangeFilter.
const LIST_OPTIONS = {
  defaultSort: { field: 'createdAt', direction: 'desc' },
  allowedSortFields: ['createdAt', 'sku'],
  filters: {
    status: multiFilter(['NEW', 'DONE'] as const),
    createdFrom: dateFilter('start'),
    createdTo: dateFilter('end-exclusive'),
  },
} as const;

const calls: object[] = [];
async function fetchProducts(query: { page: number; size: number }): Promise<PagedModel<Product>> {
  calls.push(query);
  return {
    content: [{ id: '1', sku: `SKU-${query.page}` }],
    page: {
      number: query.page,
      size: query.size,
      totalElements: 95,
      totalPages: 5,
    },
  };
}

function ProductList() {
  const list = useListState(LIST_OPTIONS);
  const products = useQuery({
    queryKey: ['products', list.query],
    queryFn: () => fetchProducts(list.query),
    placeholderData: (previous) => previous,
  });
  return (
    <>
      <DateRangeFilter
        value={{ from: list.filters.createdFrom, to: list.filters.createdTo }}
        onChange={(range) => list.setFilters({ createdFrom: range.from, createdTo: range.to })}
      />
      <DataTable
        label="Products"
        columns={[{ accessor: 'sku', title: 'SKU', sortable: true }]}
        data={products.data}
        isLoading={products.isLoading}
        isFetching={products.isFetching}
        error={products.error}
        onRetry={() => void products.refetch()}
        {...list.tableProps}
      />
      <Search />
    </>
  );
}

function Search() {
  return <output data-testid="search">{useLocation().search}</output>;
}

const search = () => screen.getByTestId('search').textContent ?? '';
const last = () => calls[calls.length - 1];

describe('DataTable wired to useListState (README sample)', () => {
  beforeEach(() => {
    calls.length = 0;
  });

  it('changes page, page size, sort and date range in the URL and in the API query', async () => {
    renderWithProviders(
      <QueryClientProvider
        client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}
      >
        <ProductList />
      </QueryClientProvider>,
      ['/seller/products'],
    );
    expect(await screen.findByText('SKU-0')).toBeInTheDocument();

    await userEvent.click(screen.getByRole('button', { name: /next page/i }));
    expect(await screen.findByText('SKU-1')).toBeInTheDocument();
    expect(search()).toBe('?page=2');
    expect(last()).toMatchObject({ page: 1, size: 20 });

    await userEvent.click(screen.getByText('SKU'));
    expect(await screen.findByText('SKU-0')).toBeInTheDocument();
    expect(search()).toBe('?sort=sku%2Cdesc');
    expect(last()).toMatchObject({ page: 0, sort: ['sku,desc'] });

    await userEvent.click(screen.getByRole('button', { name: '20' }));
    await userEvent.click(await screen.findByText('50'));
    expect(search()).toBe('?sort=sku%2Cdesc&size=50');
    expect(last()).toMatchObject({ page: 0, size: 50 });

    await userEvent.type(screen.getByLabelText('From'), '2026-03-10');
    await userEvent.type(screen.getByLabelText('To'), '2026-03-12');
    await userEvent.tab();
    expect(search()).toContain('createdFrom=2026-03-10');
    expect(search()).toContain('createdTo=2026-03-12');
    expect(search()).toContain('size=50');
    const query = last() as { createdFrom: string; createdTo: string };
    expect(new Date(query.createdFrom).getDate()).toBe(10);
    expect(new Date(query.createdTo).getDate()).toBe(13);
  });
});
