import { Alert, Anchor, Button, Group, MultiSelect, Stack, Text, Title } from '@mantine/core';
import { Link, useLocation, useNavigate } from 'react-router-dom';
import { errorMessage } from '../api/problemMessages';
import { DataTable, type DataTableColumn } from '../components/DataTable';
import { SearchInput } from '../components/SearchInput';
import { multiFilter, singleFilter, useListState } from '../lists/useListState';
import { formatDateTime } from '../products/labels';
import { useStockSummary, useUnits } from './api';
import { STATUS_OPTIONS, STATUSES } from './labels';
import type { Unit, UnitStatus } from './types';
import { UnitStatusBadge } from './UnitStatusBadge';
import { Wrap } from './Wrap';

const LIST_OPTIONS = {
  defaultSort: { field: 'createdAt', direction: 'desc' },
  allowedSortFields: ['createdAt', 'updatedAt', 'barcode'],
  filters: {
    productId: singleFilter(),
    status: multiFilter(STATUSES),
    barcode: singleFilter(),
  },
} as const;

const MAX_BARCODE = 20;

/** Says which product the list is limited to (the units themselves carry only the SKU). */
function ProductFilter({ productId, onClear }: { productId: string; onClear: () => void }) {
  const product = useStockSummary(productId);
  const data = product.data;
  return (
    <Alert color={product.error ? 'red' : 'blue'} role={product.error ? 'alert' : 'status'}>
      <Group justify="space-between">
        <Stack gap={4}>
          {product.error && <Text>{errorMessage(product.error)}</Text>}
          {!data && !product.error && <Text>Loading the product…</Text>}
          {data && (
            <Text style={{ overflowWrap: 'anywhere' }}>
              Units of {data.sku} · {data.name}
              {data.active ? '' : ' (inactive product)'}
            </Text>
          )}
          {data?.trackingMode === 'QUANTITY' && (
            <Text size="sm">
              This product is tracked by quantity, so it has no individual units.
            </Text>
          )}
        </Stack>
        <Button variant="default" onClick={onClear}>
          Show all products
        </Button>
      </Group>
    </Alert>
  );
}

/** UC-INVENTORY-002: the seller's serialized units, without location or warehouse. */
export function UnitListPage({ basePath }: { basePath: string }) {
  const navigate = useNavigate();
  const { search } = useLocation();
  const list = useListState(LIST_OPTIONS);
  const { productId, status, barcode } = list.filters;
  const units = useUnits(list.query);
  const filtered = Boolean(status || barcode);
  // lets the detail page lead back to the same filters and page
  const state = { listSearch: search };

  const columns: DataTableColumn<Unit>[] = [
    {
      accessor: 'barcode',
      title: 'Barcode',
      sortable: true,
      noWrap: true,
      render: (u) => (
        <Anchor
          component={Link}
          to={`${basePath}/units/${u.unitId}`}
          state={state}
          onClick={(e: React.MouseEvent) => e.stopPropagation()}
        >
          {u.barcode}
        </Anchor>
      ),
    },
    {
      accessor: 'sku',
      title: 'SKU',
      render: (u) => (
        <Wrap miw={110} maw={240}>
          {u.sku ?? 'Not known yet'}
        </Wrap>
      ),
    },
    {
      accessor: 'manufacturerSerial',
      title: 'Manufacturer serial',
      render: (u) => (
        <Wrap miw={110} maw={240}>
          {u.manufacturerSerial ?? '-'}
        </Wrap>
      ),
    },
    { accessor: 'status', title: 'Status', render: (u) => <UnitStatusBadge status={u.status} /> },
    {
      accessor: 'updatedAt',
      title: 'Last changed',
      sortable: true,
      render: (u) => formatDateTime(u.updatedAt),
    },
  ];

  return (
    <Stack>
      <Group justify="space-between">
        <Title order={2}>Serialized units</Title>
        <Button component={Link} to={basePath} variant="default">
          Back to stock
        </Button>
      </Group>
      {productId && (
        <ProductFilter
          productId={productId}
          onClear={() => list.setFilters({ productId: undefined })}
        />
      )}
      <Group align="flex-start">
        <SearchInput
          label="Barcode"
          placeholder="Full barcode, exact case"
          value={barcode}
          onChange={(value) => list.setFilters({ barcode: value })}
          validate={(value) =>
            value.length > MAX_BARCODE
              ? `A barcode has at most ${MAX_BARCODE} characters`
              : undefined
          }
        />
        <MultiSelect
          label="Status"
          placeholder={status ? undefined : 'All'}
          clearable
          data={STATUS_OPTIONS}
          value={status ?? []}
          onChange={(value) => list.setFilters({ status: value as UnitStatus[] })}
        />
      </Group>
      <DataTable
        label="Serialized units"
        idAccessor="unitId"
        columns={columns}
        data={units.data}
        isLoading={units.isLoading}
        isFetching={units.isFetching}
        error={units.error}
        onRetry={() => void units.refetch()}
        onRowClick={(u) => void navigate(`${basePath}/units/${u.unitId}`, { state })}
        emptyTitle={
          filtered
            ? 'No units match the filters'
            : productId
              ? 'No units for this product'
              : 'No serialized units yet'
        }
        emptyDescription={
          filtered || productId
            ? undefined
            : 'Units of serialized products appear here after the warehouse has received them.'
        }
        emptyAction={
          filtered ? (
            <Button
              variant="default"
              onClick={() => list.setFilters({ status: undefined, barcode: undefined })}
            >
              Clear filters
            </Button>
          ) : undefined
        }
        {...list.tableProps}
      />
    </Stack>
  );
}
