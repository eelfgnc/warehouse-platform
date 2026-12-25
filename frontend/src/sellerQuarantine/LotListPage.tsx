import { Anchor, Button, Group, Select, Stack, Text, Title } from '@mantine/core';
import { Link, useLocation, useNavigate } from 'react-router-dom';
import { DataTable, type DataTableColumn } from '../components/DataTable';
import { singleFilter, useListState } from '../lists/useListState';
import { useProduct } from '../products/api';
import { formatDateTime } from '../products/labels';
import { Wrap } from '../stock/Wrap';
import { useLots } from './api';
import { LOT_STATUS_LABELS, LOT_STATUSES } from './labels';
import { LotStatusBadge } from './LotStatusBadge';
import { SELLER_QUARANTINE_PATH } from './paths';
import type { Lot, LotStatus } from './types';

const LIST_OPTIONS = {
  defaultSort: { field: 'createdAt', direction: 'desc' },
  allowedSortFields: ['createdAt'],
  filters: {
    status: singleFilter<LotStatus | 'ALL'>([...LOT_STATUSES, 'ALL']),
    productId: singleFilter(),
  },
} as const;

const UUID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;

function ProductFilter({ productId, onClear }: { productId: string; onClear: () => void }) {
  const product = useProduct(productId).data;
  return (
    <Group gap="xs">
      <Text>Product: {product ? `${product.sku} - ${product.name}` : 'one product'}</Text>
      <Button variant="default" onClick={onClear}>
        Show all products
      </Button>
    </Group>
  );
}

/** UC-INVENTORY-005, seller list: the lots that wait for a decision come first. */
export function LotListPage() {
  const navigate = useNavigate();
  const listSearch = useLocation().search;
  const list = useListState(LIST_OPTIONS);
  const status = list.filters.status ?? 'AWAITING_DECISION';
  // a hand-edited ID in the address would only be answered with an error
  const productId = UUID.test(list.filters.productId ?? '') ? list.filters.productId : undefined;
  const { page, size, sort } = list.query;
  const lots = useLots({
    page,
    size,
    sort,
    status: status === 'ALL' ? undefined : [status],
    productId,
  });

  const columns: DataTableColumn<Lot>[] = [
    {
      accessor: 'lotNumber',
      title: 'Lot',
      render: (lot) => (
        <Anchor
          component={Link}
          to={`${SELLER_QUARANTINE_PATH}/${lot.lotId}`}
          state={{ listSearch }}
          style={{ whiteSpace: 'nowrap' }}
          onClick={(e: React.MouseEvent) => e.stopPropagation()}
        >
          {lot.lotNumber}
        </Anchor>
      ),
    },
    {
      accessor: 'status',
      title: 'Status',
      render: (lot) => <LotStatusBadge status={lot.status} />,
    },
    { accessor: 'sku', title: 'SKU', render: (lot) => <Wrap miw={96}>{lot.sku}</Wrap> },
    {
      accessor: 'quantity',
      title: 'Units',
      textAlign: 'right',
      render: (lot) => lot.quantity.toLocaleString('en-US'),
    },
    {
      accessor: 'sourceType',
      title: 'Source',
      render: (lot) => (
        <Wrap miw={120}>
          {lot.sourceType === 'INSPECTION'
            ? `Inspection of ${lot.sourceShipmentNumber ?? 'a shipment'}`
            : 'Stock adjustment'}
        </Wrap>
      ),
    },
    {
      accessor: 'createdAt',
      title: 'Created',
      sortable: true,
      render: (lot) => formatDateTime(lot.createdAt),
    },
  ];

  let emptyTitle = 'No quarantine lots';
  if (status === 'AWAITING_DECISION') emptyTitle = 'No lots are waiting for your decision';
  else if (status !== 'ALL') emptyTitle = `No lots with the status "${LOT_STATUS_LABELS[status]}"`;

  return (
    <Stack>
      <Title order={2}>Quarantine</Title>
      <Text c="dimmed">
        Goods that were rejected or found damaged. They are not sold until you decide whether they
        are disposed of or returned.
      </Text>
      <Group align="flex-end">
        <Select
          label="Status"
          allowDeselect={false}
          data={[
            { value: 'ALL', label: 'All statuses' },
            ...LOT_STATUSES.map((value) => ({ value, label: LOT_STATUS_LABELS[value] })),
          ]}
          value={status}
          onChange={(value) => list.setFilters({ status: value as LotStatus | 'ALL' })}
        />
        {productId && (
          <ProductFilter
            productId={productId}
            onClear={() => list.setFilters({ productId: undefined })}
          />
        )}
      </Group>
      <DataTable
        label="Quarantine lots"
        idAccessor="lotId"
        columns={columns}
        data={lots.data}
        isLoading={lots.isLoading}
        isFetching={lots.isFetching}
        error={lots.error}
        onRetry={() => void lots.refetch()}
        onRowClick={(lot) =>
          void navigate(`${SELLER_QUARANTINE_PATH}/${lot.lotId}`, { state: { listSearch } })
        }
        emptyTitle={emptyTitle}
        emptyAction={
          status === 'ALL' && !productId ? undefined : (
            <Button
              variant="default"
              onClick={() => list.setFilters({ status: 'ALL', productId: undefined })}
            >
              Show all lots
            </Button>
          )
        }
        {...list.tableProps}
      />
    </Stack>
  );
}
