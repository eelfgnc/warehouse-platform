import { Alert, Button, Group, Paper, Stack, Text, Title } from '@mantine/core';
import { Link, useParams } from 'react-router-dom';
import { errorMessage } from '../api/problemMessages';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import { useProduct } from '../products/api';
import { useStaffStockItems } from '../stock/staffApi';
import { isUuid } from '../stock/staffFilters';
import { Wrap } from '../stock/Wrap';
import { useWarehouses } from '../warehouses/api';
import { MoveForm } from './MoveForm';
import { count } from './moveValues';
import { NEW_MOVE_PATH } from './paths';

const WAREHOUSE_SORT = ['code,asc'];

function Source({ productId, locationId }: { productId: string; locationId: string }) {
  const stock = useStaffStockItems({
    productId,
    locationId,
    includeEmpty: true,
    page: 0,
    size: 1,
  });
  const product = useProduct(productId).data;
  const warehouses = useWarehouses(WAREHOUSE_SORT).data;
  const item = stock.data?.content[0];

  if (stock.isPending) return <LoadingState />;
  // loaded numbers stay when reading them again fails, and so do the entries
  if (!item) {
    if (stock.error) {
      return (
        <ErrorState message={errorMessage(stock.error)} onRetry={() => void stock.refetch()} />
      );
    }
    return (
      <Alert color="blue" role="alert" title="Nothing to move">
        This location holds none of this product, or it is not in your warehouses.
      </Alert>
    );
  }
  const warehouse = warehouses?.find((w) => w.id === item.warehouseId)?.code;
  const sku = item.sku ?? 'Product not known yet';

  return (
    <Stack>
      <Paper withBorder p="md" role="group" aria-label="Source">
        <Stack gap="xs">
          <Wrap>
            <Text fw={700}>
              {sku}
              {product && ` · ${product.name}`}
            </Text>
            <Text size="lg">
              From: <b>{item.locationCode ?? 'Location not known yet'}</b>
              {warehouse && ` (warehouse ${warehouse})`}
            </Text>
          </Wrap>
          <Text role="status">
            On hand {count(item.onHand)}, reserved {count(item.reserved)},{' '}
            <b>available to move {count(item.available)}</b>
          </Text>
          {item.reserved > 0 && (
            <Text size="sm">
              The {count(item.reserved)} reserved for orders stay here until they are picked or the
              order is cancelled.
            </Text>
          )}
          <Group>
            <Button
              variant="default"
              loading={stock.isFetching}
              onClick={() => void stock.refetch()}
            >
              Refresh numbers
            </Button>
          </Group>
        </Stack>
      </Paper>
      {stock.error && (
        <ErrorState message={errorMessage(stock.error)} onRetry={() => void stock.refetch()} />
      )}
      {item.available === 0 && (
        <Alert color="orange" title="Nothing can be moved from here now">
          {item.reserved > 0
            ? 'Everything here is reserved for orders.'
            : 'This location no longer holds any of this product.'}
        </Alert>
      )}
      {/* stays when nothing is left, so that entries and an unconfirmed move are not lost */}
      <MoveForm stock={item} />
    </Stack>
  );
}

/** UC-INVENTORY-021, the move of one product out of one location. */
export function MoveFromPage() {
  const { productId = '', locationId = '' } = useParams();
  return (
    <Stack maw={960}>
      <Group justify="space-between">
        <Title order={2}>Move stock</Title>
        <Button component={Link} to={NEW_MOVE_PATH} variant="default">
          Choose another source
        </Button>
      </Group>
      {isUuid(productId) && isUuid(locationId) ? (
        <Source key={`${productId}/${locationId}`} productId={productId} locationId={locationId} />
      ) : (
        <Alert color="red" role="alert" title="This address is not valid">
          Choose the product and the source location again.
        </Alert>
      )}
    </Stack>
  );
}
