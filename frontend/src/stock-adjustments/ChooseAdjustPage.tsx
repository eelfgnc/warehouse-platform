import { Alert, Button, Group, Select, Stack, Text, Title } from '@mantine/core';
import { useRef, useState } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import { MAX_PAGE_SIZE } from '../api/paging';
import { errorMessage } from '../api/problemMessages';
import { useCurrentUser } from '../auth/useCurrentUser';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import { count } from '../stock-moves/moveValues';
import { TargetLocationField } from '../stock-moves/TargetLocationField';
import { useStaffStockItems } from '../stock/staffApi';
import { isUuid } from '../stock/staffFilters';
import { ProductFilter } from '../stock/StaffStockFilters';
import { useWarehouses } from '../warehouses/api';
import { adjustPath } from './paths';

const WAREHOUSE_SORT = ['code,asc'];

const RULES = {
  deactivated: 'is deactivated. Move its stock to an active location before you adjust it.',
  storageOnly: 'Only stock at a storage location can be adjusted.',
};

/** Where the product is recorded, and any other storage location for what is found there. */
function Locations({ productId }: { productId: string }) {
  const navigate = useNavigate();
  const stock = useStaffStockItems({ productId, page: 0, size: MAX_PAGE_SIZE });
  const warehouses = useWarehouses(WAREHOUSE_SORT);
  const warehouseIds = useCurrentUser()?.warehouseIds ?? [];
  const own = (warehouses.data ?? []).filter(
    (w) => warehouseIds.length === 0 || warehouseIds.includes(w.id),
  );
  const [chosen, setChosen] = useState<string | null>(null);
  const warehouseId = chosen ?? (own.length === 1 ? own[0]?.id : undefined);
  const field = useRef<HTMLInputElement>(null);

  if (stock.isPending) return <LoadingState />;
  if (stock.error)
    return <ErrorState message={errorMessage(stock.error)} onRetry={() => void stock.refetch()} />;
  const items = [...stock.data.content].sort((a, b) =>
    (a.locationCode ?? '').localeCompare(b.locationCode ?? '', 'en', { numeric: true }),
  );

  return (
    <Stack>
      <Stack role="group" aria-label="Locations with this product" gap="xs">
        <Text fw={500}>Adjust at which location?</Text>
        {items.length === 0 && <Text>No location of your warehouses holds this product.</Text>}
        {items.map((item) => {
          const warehouse = warehouses.data?.find((w) => w.id === item.warehouseId)?.code;
          return (
            <Group key={item.stockItemId}>
              <Button component={Link} to={adjustPath(productId, item.locationId)} miw={180}>
                {item.locationCode ?? 'Location not known yet'}
                {warehouse ? ` (${warehouse})` : ''}
              </Button>
              <Text>
                On hand {count(item.onHand)}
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
      <Stack gap="xs">
        <Text fw={500}>Found somewhere else?</Text>
        {warehouses.error && (
          <Alert color="red" role="alert" title="The warehouses could not be loaded">
            <Stack gap="xs" align="flex-start">
              {errorMessage(warehouses.error)}
              <Button variant="default" onClick={() => void warehouses.refetch()}>
                Load warehouses again
              </Button>
            </Stack>
          </Alert>
        )}
        {own.length > 1 && (
          <Select
            label="Warehouse"
            placeholder="Select a warehouse"
            maw={360}
            data={own.map((w) => ({ value: w.id, label: `${w.code} - ${w.name}` }))}
            value={chosen}
            onChange={setChosen}
          />
        )}
        {warehouseId && (
          <TargetLocationField
            key={warehouseId}
            warehouseId={warehouseId}
            label="Location where it was found"
            rules={RULES}
            autoFocus={false}
            value={null}
            inputRef={field}
            error={undefined}
            onChange={(target) => {
              if (target) void navigate(adjustPath(productId, target.id));
            }}
          />
        )}
      </Stack>
    </Stack>
  );
}

/** The way in from the menu: first the product, then the location. */
export function ChooseAdjustPage() {
  const [params, setParams] = useSearchParams();
  const raw = params.get('productId') ?? '';
  const productId = isUuid(raw) ? raw : undefined;
  return (
    <Stack maw={960}>
      <Title order={2}>Adjust stock</Title>
      <ProductFilter
        allLabel="Choose a product"
        values={{ productId }}
        onChange={(next) =>
          setParams(next.productId ? { productId: next.productId } : {}, { replace: true })
        }
      />
      {productId && <Locations key={productId} productId={productId} />}
    </Stack>
  );
}
