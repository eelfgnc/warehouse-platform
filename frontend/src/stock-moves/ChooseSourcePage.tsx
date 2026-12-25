import { Button, Group, Stack, Text, Title } from '@mantine/core';
import { Link, useSearchParams } from 'react-router-dom';
import { MAX_PAGE_SIZE } from '../api/paging';
import { EmptyState } from '../components/EmptyState';
import { errorMessage } from '../api/problemMessages';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import { useStaffStockItems } from '../stock/staffApi';
import { STAFF_STOCK_PATH } from '../stock/staffPaths';
import { isUuid } from '../stock/staffFilters';
import { ProductFilter } from '../stock/StaffStockFilters';
import { useWarehouses } from '../warehouses/api';
import { count } from './moveValues';
import { moveFromPath } from './paths';

const WAREHOUSE_SORT = ['code,asc'];

/** Where the product is, and how much of it is free to move. */
function Sources({ productId }: { productId: string }) {
  const stock = useStaffStockItems({ productId, page: 0, size: MAX_PAGE_SIZE });
  const warehouses = useWarehouses(WAREHOUSE_SORT).data;
  if (stock.isPending) return <LoadingState />;
  if (stock.error)
    return <ErrorState message={errorMessage(stock.error)} onRetry={() => void stock.refetch()} />;
  const items = [...stock.data.content].sort((a, b) =>
    (a.locationCode ?? '').localeCompare(b.locationCode ?? '', 'en', { numeric: true }),
  );
  if (items.length === 0) {
    return (
      <EmptyState
        title="No stock of this product"
        description="No location of your warehouses holds it."
      />
    );
  }
  return (
    <Stack role="group" aria-label="Source locations" gap="xs">
      <Text fw={500}>Move from which location?</Text>
      {items.map((item) => {
        const warehouse = warehouses?.find((w) => w.id === item.warehouseId)?.code;
        const name = `${item.locationCode ?? 'Location not known yet'}${warehouse ? ` (${warehouse})` : ''}`;
        const numbers = `${count(item.available)} of ${count(item.onHand)} can be moved`;
        return (
          <Group key={item.stockItemId}>
            {item.available > 0 ? (
              <Button component={Link} to={moveFromPath(productId, item.locationId)} miw={180}>
                {name}
              </Button>
            ) : (
              <Button disabled miw={180}>
                {name}
              </Button>
            )}
            <Text>
              {numbers}
              {item.reserved > 0 && `, ${count(item.reserved)} reserved for orders`}
            </Text>
          </Group>
        );
      })}
      {stock.data.page.totalElements > items.length && (
        <Text>
          Only the first {items.length} locations are listed. Find the others on the stock screen.
        </Text>
      )}
    </Stack>
  );
}

/** The way in from the menu: first the product, then the location it is moved out of. */
export function ChooseSourcePage() {
  const [params, setParams] = useSearchParams();
  const raw = params.get('productId') ?? '';
  const productId = isUuid(raw) ? raw : undefined;
  return (
    <Stack maw={960}>
      <Title order={2}>Move stock</Title>
      <Text>
        To empty a location, open the stock filtered by that location and choose Move on each line.
      </Text>
      <Group>
        <Button component={Link} to={STAFF_STOCK_PATH} variant="default">
          Open the stock
        </Button>
      </Group>
      <ProductFilter
        allLabel="Choose a product"
        values={{ productId }}
        onChange={(next) =>
          setParams(next.productId ? { productId: next.productId } : {}, { replace: true })
        }
      />
      {productId && <Sources key={productId} productId={productId} />}
    </Stack>
  );
}
