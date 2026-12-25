import { Anchor, Badge, Button, Group, Stack, Switch, Text, Title } from '@mantine/core';
import { useEffect, useState } from 'react';
import { Link, useLocation } from 'react-router-dom';
import { DataTable, type DataTableColumn } from '../components/DataTable';
import { SearchInput } from '../components/SearchInput';
import { singleFilter, useListState } from '../lists/useListState';
import { TRACKING_MODE_LABELS } from '../products/labels';
import { useStockSummaries } from './api';
import { StockLegend } from './StockLegend';
import { ThresholdDialog } from './ThresholdDialog';
import type { StockSummary } from './types';
import { Wrap } from './Wrap';

const LIST_OPTIONS = {
  defaultSort: { field: 'createdAt', direction: 'desc' },
  allowedSortFields: ['createdAt', 'sku', 'name', 'available'],
  filters: {
    q: singleFilter(),
    lowStock: singleFilter(['true'] as const),
  },
} as const;

const MAX_SEARCH = 200;
const count = (value: number) => value.toLocaleString('en-US');

/** So that "low" does not rest on the colour of the badge. */
const WarningIcon = () => (
  <svg width="12" height="12" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
    <path d="M12 2 1 21h22L12 2Zm-1 7h2v6h-2V9Zm0 8h2v2h-2v-2Z" />
  </svg>
);

/** UC-INVENTORY-001: stock totals per product, without any warehouse data. */
export function StockListPage({ basePath }: { basePath: string }) {
  const list = useListState(LIST_OPTIONS);
  const { q, lowStock } = list.filters;
  const { page, size, sort } = list.query;
  const stock = useStockSummaries({
    page,
    size,
    sort,
    q,
    lowStock: lowStock ? true : undefined,
  });
  const filtered = Boolean(q || lowStock);
  // lets the correction history lead back to the same filters and page
  const { search } = useLocation();
  const [editing, setEditing] = useState<{ product: StockSummary; opened: boolean; nr: number }>();

  // a changed threshold can take the last product off this page of the low-stock filter
  const totalPages = stock.data?.page.totalPages ?? 0;
  const pastTheEnd = !stock.isFetching && totalPages > 0 && page >= totalPages;
  const { state, onStateChange } = list.tableProps;
  useEffect(() => {
    if (pastTheEnd) onStateChange({ ...state, page: totalPages - 1 });
  }, [pastTheEnd, totalPages, state, onStateChange]);

  const columns: DataTableColumn<StockSummary>[] = [
    {
      accessor: 'sku',
      title: 'SKU',
      sortable: true,
      render: (s) => (
        <Wrap miw={110} maw={160}>
          <Anchor component={Link} to={`/seller/products/${s.productId}`} inherit>
            {s.sku}
          </Anchor>
        </Wrap>
      ),
    },
    {
      accessor: 'name',
      title: 'Product',
      sortable: true,
      render: (s) => (
        <Wrap miw={160} maw={320}>
          {s.name}
          {!s.active && (
            <Badge color="gray" ml="xs">
              Inactive
            </Badge>
          )}
        </Wrap>
      ),
    },
    {
      accessor: 'trackingMode',
      title: 'Tracking',
      render: (s) => TRACKING_MODE_LABELS[s.trackingMode] ?? s.trackingMode,
    },
    { accessor: 'onHand', title: 'On hand', textAlign: 'right', render: (s) => count(s.onHand) },
    {
      accessor: 'reserved',
      title: 'Reserved',
      textAlign: 'right',
      render: (s) => count(s.reserved),
    },
    {
      accessor: 'available',
      title: 'Available',
      sortable: true,
      textAlign: 'right',
      render: (s) => (
        <Text span fw={700} inherit>
          {count(s.available)}
        </Text>
      ),
    },
    {
      accessor: 'quarantined',
      title: 'In quarantine',
      textAlign: 'right',
      render: (s) => count(s.quarantined),
    },
    {
      accessor: 'lowStock',
      title: 'Low stock',
      render: (s) => (
        <Stack gap={2} align="flex-start">
          {s.lowStock && (
            <Badge color="orange" miw="max-content" leftSection={<WarningIcon />}>
              Low stock
            </Badge>
          )}
          <Text size="xs" c="dimmed">
            {s.threshold === undefined ? 'No threshold' : `Threshold: ${count(s.threshold)}`}
          </Text>
          <Button
            variant="subtle"
            size="compact-sm"
            aria-label={`${s.threshold === undefined ? 'Set' : 'Change'} threshold of ${s.sku}`}
            onClick={() =>
              setEditing((previous) => ({ product: s, opened: true, nr: (previous?.nr ?? 0) + 1 }))
            }
          >
            {s.threshold === undefined ? 'Set threshold' : 'Change'}
          </Button>
        </Stack>
      ),
    },
    {
      accessor: 'units',
      title: 'Units',
      noWrap: true,
      render: (s) =>
        s.trackingMode === 'SERIALIZED' ? (
          <Anchor
            component={Link}
            to={`${basePath}/units?productId=${s.productId}`}
            aria-label={`View units of ${s.sku}`}
          >
            View units
          </Anchor>
        ) : (
          '-'
        ),
    },
    {
      accessor: 'corrections',
      title: 'Corrections',
      noWrap: true,
      render: (s) => (
        <Anchor
          component={Link}
          to={`${basePath}/${s.productId}/corrections`}
          state={{ listSearch: search }}
          aria-label={`View corrections of ${s.sku}`}
        >
          View
        </Anchor>
      ),
    },
  ];

  return (
    <Stack>
      <Group justify="space-between">
        <Title order={2}>Stock</Title>
        <Button component={Link} to={`${basePath}/units`} variant="default">
          Serialized units
        </Button>
      </Group>
      <StockLegend />
      <Group align="flex-end">
        <SearchInput
          label="Search"
          placeholder="SKU or name"
          value={q}
          onChange={(value) => list.setFilters({ q: value })}
          validate={(value) =>
            value.length > MAX_SEARCH ? `Use at most ${MAX_SEARCH} characters` : undefined
          }
        />
        <Switch
          label="Low stock only"
          mb={8}
          checked={lowStock === 'true'}
          onChange={(e) =>
            list.setFilters({ lowStock: e.currentTarget.checked ? 'true' : undefined })
          }
        />
      </Group>
      <DataTable
        label="Stock"
        idAccessor="productId"
        columns={columns}
        data={stock.data}
        isLoading={stock.isLoading}
        isFetching={stock.isFetching}
        error={stock.error}
        onRetry={() => void stock.refetch()}
        emptyTitle={
          lowStock && !q
            ? 'No products are low on stock'
            : filtered
              ? 'No products match the filters'
              : 'No products yet'
        }
        emptyDescription={
          filtered ? undefined : 'Your products and their stock appear here once you create them.'
        }
        emptyAction={
          filtered ? (
            <Button variant="default" onClick={list.resetFilters}>
              Clear filters
            </Button>
          ) : (
            <Button component={Link} to="/seller/products/new">
              Create product
            </Button>
          )
        }
        {...list.tableProps}
      />
      {editing && (
        <ThresholdDialog
          key={editing.nr}
          product={editing.product}
          opened={editing.opened}
          onClose={() => setEditing({ ...editing, opened: false })}
        />
      )}
    </Stack>
  );
}
