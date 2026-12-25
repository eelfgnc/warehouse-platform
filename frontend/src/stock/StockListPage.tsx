import { Anchor, Badge, Button, Group, Stack, Switch, Text, Title } from '@mantine/core';
import { Link } from 'react-router-dom';
import { DataTable, type DataTableColumn } from '../components/DataTable';
import { SearchInput } from '../components/SearchInput';
import { singleFilter, useListState } from '../lists/useListState';
import { TRACKING_MODE_LABELS } from '../products/labels';
import { useStockSummaries } from './api';
import { StockLegend } from './StockLegend';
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
            <Badge color="orange" miw="max-content">
              Low stock
            </Badge>
          )}
          <Text size="xs" c="dimmed">
            {s.threshold === undefined ? 'No threshold' : `Threshold: ${count(s.threshold)}`}
          </Text>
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
        emptyTitle={filtered ? 'No products match the filters' : 'No products yet'}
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
    </Stack>
  );
}
