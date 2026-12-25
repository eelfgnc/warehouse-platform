import { Alert, Button, Group, Modal, Stack, Table, Text, Title } from '@mantine/core';
import { useDisclosure } from '@mantine/hooks';
import { notifications } from '@mantine/notifications';
import { useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { errorMessage } from '../api/problemMessages';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import { HistoryPanel } from '../history/HistoryPanel';
import { useProduct, useToggleProductActive } from './api';
import { formatDateTime, TRACKING_MODE_LABELS } from './labels';
import { ProductStatus } from './ProductStatus';
import type { Product } from './types';

interface ProductDetailPageProps {
  basePath: string;
  /** Only the seller edits a product (UC-CATALOG-003). */
  canEdit?: boolean;
  /** Seller and admin (UC-CATALOG-004). */
  canChangeStatus?: boolean;
  showSeller?: boolean;
  /** The activity history is the seller's own view (UC-ACTIVITY-002); staff would get a 403. */
  showHistory?: boolean;
}

export function ProductDetailPage({
  basePath,
  canEdit = false,
  canChangeStatus = false,
  showSeller = false,
  showHistory = false,
}: ProductDetailPageProps) {
  const { productId = '' } = useParams();
  const query = useProduct(productId);
  const product = query.data;

  if (!product) {
    return query.error ? (
      <ErrorState message={errorMessage(query.error)} onRetry={() => void query.refetch()} />
    ) : (
      <LoadingState />
    );
  }

  const rows: [string, React.ReactNode][] = [
    ['SKU', product.sku],
    ...(showSeller ? [['Seller ID', product.sellerId] as [string, string]] : []),
    ['Description', product.description || '-'],
    ['Barcode', product.barcode ?? '-'],
    [
      'Tracking mode',
      `${TRACKING_MODE_LABELS[product.trackingMode] ?? product.trackingMode}${
        product.trackingModeLocked ? ' (locked)' : ''
      }`,
    ],
    ['Weight', `${product.weightGrams.toLocaleString('en-US')} g`],
    [
      'Length × width × height',
      `${product.lengthMm} × ${product.widthMm} × ${product.heightMm} mm`,
    ],
    ['Created', formatDateTime(product.createdAt)],
    ['Last changed', formatDateTime(product.updatedAt)],
  ];

  return (
    <Stack>
      <Group justify="space-between">
        <Group>
          <Title order={2}>{product.name}</Title>
          <ProductStatus active={product.active} />
        </Group>
        <Group>
          <Button component={Link} to={basePath} variant="default">
            Back to products
          </Button>
          {canEdit && (
            <Button component={Link} to={`${basePath}/${product.id}/edit`}>
              Edit
            </Button>
          )}
          {canChangeStatus && <StatusAction product={product} />}
        </Group>
      </Group>
      <Table variant="vertical" withTableBorder>
        <Table.Tbody>
          {rows.map(([label, value]) => (
            <Table.Tr key={label}>
              <Table.Th w={220}>{label}</Table.Th>
              <Table.Td>{value}</Table.Td>
            </Table.Tr>
          ))}
        </Table.Tbody>
      </Table>
      {showHistory && <HistoryPanel resourceId={product.id} />}
    </Stack>
  );
}

function StatusAction({ product }: { product: Product }) {
  // The product as it was when the dialog opened. The dialog keeps this action even if a reload shows
  // that someone else changed the status; otherwise the same button would then do the opposite.
  const [target, setTarget] = useState<Product>();
  const [opened, { open, close }] = useDisclosure();
  const toggle = useToggleProductActive();
  const verbOf = (p: Product) => (p.active ? 'Deactivate' : 'Reactivate');
  const deactivates = target?.active ?? product.active;
  const verb = verbOf(target ?? product);
  const alreadyDone = target !== undefined && product.active !== target.active;

  const confirm = () =>
    // same action, with the version that is current now
    toggle.mutate(product, {
      onSuccess: (changed) => {
        close();
        notifications.show({
          message: `${changed.name} is now ${changed.active ? 'active' : 'inactive'}.`,
        });
      },
    });

  return (
    <>
      <Button
        variant="default"
        onClick={() => {
          toggle.reset();
          setTarget(product);
          open();
        }}
      >
        {verbOf(product)}
      </Button>
      <Modal opened={opened} onClose={close} title={`${verb} product`}>
        <Stack>
          {alreadyDone && !toggle.isPending && !toggle.isSuccess && (
            <Alert color="blue" role="alert">
              Someone else already {deactivates ? 'deactivated' : 'reactivated'} this product. There
              is nothing left to do.
            </Alert>
          )}
          {!alreadyDone && toggle.error && (
            <Alert color="red" role="alert">
              {errorMessage(toggle.error)}
            </Alert>
          )}
          <Text>
            {deactivates
              ? 'New inbound shipments and orders can no longer use this product. Existing stock and open orders are not affected.'
              : 'New inbound shipments and orders can use this product again.'}
          </Text>
          <Group justify="flex-end">
            <Button variant="default" onClick={close}>
              Cancel
            </Button>
            <Button
              color={deactivates ? 'red' : undefined}
              disabled={alreadyDone}
              loading={toggle.isPending}
              onClick={confirm}
            >
              {verb} product
            </Button>
          </Group>
        </Stack>
      </Modal>
    </>
  );
}
