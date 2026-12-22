import { Alert, Button, Group, Modal, Stack, Table, Text, Title } from '@mantine/core';
import { useDisclosure } from '@mantine/hooks';
import { notifications } from '@mantine/notifications';
import { Link, useParams } from 'react-router-dom';
import { errorMessage } from '../api/problemMessages';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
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
}

export function ProductDetailPage({
  basePath,
  canEdit = false,
  canChangeStatus = false,
  showSeller = false,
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
    </Stack>
  );
}

function StatusAction({ product }: { product: Product }) {
  const [opened, { open, close }] = useDisclosure();
  const toggle = useToggleProductActive();
  const verb = product.active ? 'Deactivate' : 'Reactivate';

  const confirm = () =>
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
          open();
        }}
      >
        {verb}
      </Button>
      <Modal opened={opened} onClose={close} title={`${verb} product`}>
        <Stack>
          {toggle.error && (
            <Alert color="red" role="alert">
              {errorMessage(toggle.error)}
            </Alert>
          )}
          <Text>
            {product.active
              ? 'New inbound shipments and orders can no longer use this product. Existing stock and open orders are not affected.'
              : 'New inbound shipments and orders can use this product again.'}
          </Text>
          <Group justify="flex-end">
            <Button variant="default" onClick={close}>
              Cancel
            </Button>
            <Button
              color={product.active ? 'red' : undefined}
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
