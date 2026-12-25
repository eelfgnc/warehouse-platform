import { Alert, Button, Group, Paper, Stack, Text, Title } from '@mantine/core';
import { Link, useParams } from 'react-router-dom';
import { errorMessage } from '../api/problemMessages';
import { useCurrentUser } from '../auth/useCurrentUser';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import { useLocationDetail } from '../locations/api';
import { useProduct } from '../products/api';
import { count } from '../stock-moves/moveValues';
import { useStaffStockItems } from '../stock/staffApi';
import { isUuid } from '../stock/staffFilters';
import { Wrap } from '../stock/Wrap';
import { useWarehouses } from '../warehouses/api';
import { AdjustmentForm } from './AdjustmentForm';
import { NEW_ADJUSTMENT_PATH } from './paths';
import type { Source } from './types';

const WAREHOUSE_SORT = ['code,asc'];

function Adjust({ productId, locationId }: { productId: string; locationId: string }) {
  const stock = useStaffStockItems({
    productId,
    locationId,
    includeEmpty: true,
    page: 0,
    size: 1,
  });
  const product = useProduct(productId);
  const location = useLocationDetail(locationId);
  const warehouses = useWarehouses(WAREHOUSE_SORT).data;
  const warehouseIds = useCurrentUser()?.warehouseIds ?? [];

  // loaded data stays when reading it again fails, and so do the entries
  if (!stock.data || !product.data || !location.data) {
    const failed = [stock, product, location].find((q) => q.error && !q.data);
    if (!failed) return <LoadingState />;
    return (
      <ErrorState message={errorMessage(failed.error)} onRetry={() => void failed.refetch()} />
    );
  }
  const item = stock.data.content[0];
  const source: Source = {
    productId,
    locationId,
    warehouseId: location.data.warehouseId,
    sellerId: product.data.sellerId,
    trackingMode: product.data.trackingMode,
    sku: product.data.sku,
    locationCode: location.data.code,
    onHand: item?.onHand ?? 0,
    reserved: item?.reserved ?? 0,
    available: item?.available ?? 0,
  };
  const warehouse = warehouses?.find((w) => w.id === source.warehouseId)?.code;
  const unusable =
    location.data.type !== 'STORAGE' ||
    !location.data.active ||
    (warehouseIds.length > 0 && !warehouseIds.includes(source.warehouseId));

  return (
    <Stack>
      <Paper withBorder p="md" role="group" aria-label="Stock to adjust">
        <Stack gap="xs">
          <Wrap>
            <Text fw={700}>
              {source.sku} · {product.data.name}
            </Text>
            <Text size="lg">
              At: <b>{source.locationCode}</b>
              {warehouse && ` (warehouse ${warehouse})`}
            </Text>
          </Wrap>
          <Text role="status">
            On hand {count(source.onHand)}, reserved {count(source.reserved)},{' '}
            <b>available {count(source.available)}</b>
          </Text>
          {source.reserved > 0 && (
            <Text size="sm">
              The {count(source.reserved)} reserved for orders cannot be removed by an adjustment.
            </Text>
          )}
          {!item && (
            <Text size="sm">
              No stock of this product is recorded here. Units that are found here can be added.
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
      {unusable && (
        <Alert color="orange" role="alert" title="This location cannot be adjusted">
          Stock can only be adjusted at an active storage location of one of your warehouses. Stock
          at a deactivated location is moved to an active one first.
        </Alert>
      )}
      <AdjustmentForm
        source={source}
        blocked={unusable}
        checking={stock.isFetching}
        checkFailed={stock.isError}
        onRecheck={() => void stock.refetch()}
      />
    </Stack>
  );
}

/** UC-INVENTORY-008 and 009: the adjustment of one product at one location. */
export function AdjustFromPage() {
  const { productId = '', locationId = '' } = useParams();
  return (
    <Stack maw={960}>
      <Group justify="space-between">
        <Title order={2}>Adjust stock</Title>
        <Button component={Link} to={NEW_ADJUSTMENT_PATH} variant="default">
          Choose other stock
        </Button>
      </Group>
      {isUuid(productId) && isUuid(locationId) ? (
        <Adjust key={`${productId}/${locationId}`} productId={productId} locationId={locationId} />
      ) : (
        <Alert color="red" role="alert" title="This address is not valid">
          Choose the product and the location again.
        </Alert>
      )}
    </Stack>
  );
}
