import { Anchor, Button, Group, Select, Stack, Title } from '@mantine/core';
import { Link, useNavigate } from 'react-router-dom';
import { DataTable, type DataTableColumn } from '../components/DataTable';
import { SearchInput } from '../components/SearchInput';
import { singleFilter, useListState } from '../lists/useListState';
import { useProducts } from './api';
import { formatDateTime, TRACKING_MODE_LABELS, TRACKING_MODE_OPTIONS } from './labels';
import { ProductStatus } from './ProductStatus';
import type { Product } from './types';

const LIST_OPTIONS = {
  defaultSort: { field: 'createdAt', direction: 'desc' },
  allowedSortFields: ['sku', 'name', 'createdAt', 'updatedAt'],
  filters: {
    q: singleFilter(),
    active: singleFilter(['true', 'false'] as const),
    trackingMode: singleFilter(['QUANTITY', 'SERIALIZED'] as const),
    sellerId: singleFilter(),
  },
} as const;

const UUID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;

interface ProductListPageProps {
  /** `/seller/products` or `/warehouse/products`; detail and form pages are below it. */
  basePath: string;
  /** Staff see the products of all sellers, read-only (UC-CATALOG-002). */
  staff?: boolean;
}

export function ProductListPage({ basePath, staff = false }: ProductListPageProps) {
  const navigate = useNavigate();
  const list = useListState(LIST_OPTIONS);
  const { q, active, trackingMode, sellerId } = list.filters;
  const { page, size, sort } = list.query;
  const products = useProducts({
    page,
    size,
    sort,
    q,
    active: active === undefined ? undefined : active === 'true',
    trackingMode: trackingMode && [trackingMode],
    sellerId: staff ? sellerId : undefined,
  });
  const filtered = Boolean(q || active || trackingMode || (staff && sellerId));

  const columns: DataTableColumn<Product>[] = [
    {
      accessor: 'sku',
      title: 'SKU',
      sortable: true,
      render: (p) => (
        <Anchor
          component={Link}
          to={`${basePath}/${p.id}`}
          onClick={(e: React.MouseEvent) => e.stopPropagation()}
        >
          {p.sku}
        </Anchor>
      ),
    },
    { accessor: 'name', title: 'Name', sortable: true },
    ...(staff ? [{ accessor: 'sellerId', title: 'Seller ID' }] : []),
    {
      accessor: 'trackingMode',
      title: 'Tracking',
      render: (p) => TRACKING_MODE_LABELS[p.trackingMode] ?? p.trackingMode,
    },
    { accessor: 'active', title: 'Status', render: (p) => <ProductStatus active={p.active} /> },
    {
      accessor: 'createdAt',
      title: 'Created',
      sortable: true,
      render: (p) => formatDateTime(p.createdAt),
    },
    {
      accessor: 'updatedAt',
      title: 'Last changed',
      sortable: true,
      render: (p) => formatDateTime(p.updatedAt),
    },
  ];

  const createButton = (
    <Button component={Link} to={`${basePath}/new`}>
      Create product
    </Button>
  );
  const clearButton = (
    <Button variant="default" onClick={list.resetFilters}>
      Clear filters
    </Button>
  );

  return (
    <Stack>
      <Group justify="space-between">
        <Title order={2}>Products</Title>
        {!staff && createButton}
      </Group>
      <Group align="flex-start">
        <SearchInput
          label="Search"
          placeholder="SKU, name or barcode"
          value={q}
          onChange={(value) => list.setFilters({ q: value })}
        />
        <Select
          label="Status"
          placeholder="All"
          clearable
          data={[
            { value: 'true', label: 'Active' },
            { value: 'false', label: 'Inactive' },
          ]}
          value={active ?? null}
          onChange={(value) => list.setFilters({ active: (value ?? undefined) as typeof active })}
        />
        <Select
          label="Tracking"
          placeholder="All"
          clearable
          data={TRACKING_MODE_OPTIONS}
          value={trackingMode ?? null}
          onChange={(value) =>
            list.setFilters({ trackingMode: (value ?? undefined) as typeof trackingMode })
          }
        />
        {staff && (
          <SearchInput
            label="Seller ID"
            value={sellerId}
            onChange={(value) => list.setFilters({ sellerId: value })}
            validate={(value) => (UUID.test(value) ? undefined : 'Enter a complete seller ID')}
          />
        )}
      </Group>
      <DataTable
        label="Products"
        columns={columns}
        data={products.data}
        isLoading={products.isLoading}
        isFetching={products.isFetching}
        error={products.error}
        onRetry={() => void products.refetch()}
        onRowClick={(p) => void navigate(`${basePath}/${p.id}`)}
        emptyTitle={filtered ? 'No products match the filters' : 'No products yet'}
        emptyDescription={
          filtered || staff ? undefined : 'Create your first product to send it to the warehouse.'
        }
        emptyAction={filtered ? clearButton : staff ? undefined : createButton}
        {...list.tableProps}
      />
    </Stack>
  );
}
