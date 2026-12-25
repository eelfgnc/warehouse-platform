import { Alert, Button, Group, Stack, Text, Title } from '@mantine/core';
import { Link, useLocation, useParams } from 'react-router-dom';
import { errorMessage } from '../api/problemMessages';
import { DataTable, type DataTableColumn } from '../components/DataTable';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import { REJECTION_REASON_LABELS } from '../inbound/labels';
import { useListState } from '../lists/useListState';
import { formatDateTime } from '../products/labels';
import { useAdjustments, useStockSummary } from './api';
import { ADJUSTMENT_REASON_LABELS } from './labels';
import type { Adjustment } from './types';
import { Wrap } from './Wrap';

/** The order is fixed by the API; the sort only satisfies the list state. */
const LIST_OPTIONS = {
  defaultSort: { field: 'adjustedAt', direction: 'desc' },
  allowedSortFields: ['adjustedAt'],
} as const;

const signed = (value: number) => value.toLocaleString('en-US', { signDisplay: 'exceptZero' });

function reason({ reasonCode, damageReasonCode }: Adjustment): string {
  const label = ADJUSTMENT_REASON_LABELS[reasonCode] ?? reasonCode;
  if (!damageReasonCode) return label;
  return `${label}: ${REJECTION_REASON_LABELS[damageReasonCode] ?? damageReasonCode}`;
}

/** Delta, reason and time, and nothing else (UC-INVENTORY-001 BR-4). */
const COLUMNS: DataTableColumn<Adjustment>[] = [
  { accessor: 'adjustedAt', title: 'Date', render: (a) => formatDateTime(a.adjustedAt) },
  {
    accessor: 'quantityDelta',
    title: 'Change',
    textAlign: 'right',
    render: (a) => signed(a.quantityDelta),
  },
  { accessor: 'reasonCode', title: 'Reason', render: (a) => <Wrap miw={120}>{reason(a)}</Wrap> },
];

/** UC-INVENTORY-001: the corrections of one product. */
export function CorrectionHistoryPage({ basePath }: { basePath: string }) {
  const { productId = '' } = useParams();
  const listSearch = (useLocation().state as { listSearch?: string } | null)?.listSearch ?? '';
  const list = useListState(LIST_OPTIONS);
  const summary = useStockSummary(productId);
  const corrections = useAdjustments(productId, list.page, list.size);
  const product = summary.data;

  const back = (
    <Button component={Link} to={`${basePath}${listSearch}`} variant="default">
      Back to stock
    </Button>
  );

  // also an unknown or another seller's product: there is nothing to list then
  if (!product) {
    return summary.error ? (
      <Stack align="flex-start">
        <ErrorState message={errorMessage(summary.error)} onRetry={() => void summary.refetch()} />
        {back}
      </Stack>
    ) : (
      <LoadingState />
    );
  }

  return (
    <Stack>
      <Group justify="space-between">
        <Title order={2}>Stock corrections</Title>
        {back}
      </Group>
      <Text style={{ overflowWrap: 'anywhere' }}>
        {product.sku} · {product.name}
        {product.active ? '' : ' (inactive product)'}
      </Text>
      <Text size="sm" c="dimmed">
        Changes that warehouse managers made to the stock of this product, newest first.
      </Text>
      {summary.error && (
        <Alert color="red" title="Could not refresh the product" role="alert">
          {errorMessage(summary.error)}
        </Alert>
      )}
      <DataTable
        label="Corrections"
        idAccessor="adjustmentId"
        columns={COLUMNS}
        data={corrections.data}
        isLoading={corrections.isLoading}
        isFetching={corrections.isFetching}
        error={corrections.error}
        onRetry={() => void corrections.refetch()}
        emptyTitle="No corrections"
        emptyDescription="The stock of this product has not been corrected."
        {...list.tableProps}
      />
    </Stack>
  );
}
