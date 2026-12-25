import { Alert, Button, Select, Stack } from '@mantine/core';
import { useDebouncedValue } from '@mantine/hooks';
import { useState } from 'react';
import { MAX_PAGE_SIZE } from '../api/paging';
import { errorMessage } from '../api/problemMessages';
import { SearchInput } from '../components/SearchInput';
import { useLocationDetail, useLocations } from '../locations/api';
import { useProduct, useProducts } from '../products/api';
import { useWarehouses } from '../warehouses/api';
import { FilterSelect } from './FilterSelect';
import { isUuid } from './staffFilters';
import type { StaffIdFilters } from './staffFilters';

const WAREHOUSE_SORT = ['code,asc'];
const ALL = '';

const useWarehouseList = () => useWarehouses(WAREHOUSE_SORT);

interface Props {
  values: StaffIdFilters;
  onChange: (values: StaffIdFilters) => void;
}

export function LocationFilter({ values, onChange }: Props) {
  const { warehouseId, locationId } = values;
  const [term, setTerm] = useState('');
  const [debounced] = useDebouncedValue(term.toUpperCase(), 300);
  const locations = useLocations({
    page: 0,
    size: MAX_PAGE_SIZE,
    sort: ['code,asc'],
    warehouseId,
    q: debounced || undefined,
  });
  const chosen = useLocationDetail(locationId ?? '').data;
  const warehouses = useWarehouseList().data;
  // the same code may exist in several warehouses
  const name = (location: { code: string; warehouseId: string }) => {
    const warehouse = warehouses?.find((w) => w.id === location.warehouseId)?.code;
    return warehouseId || !warehouse ? location.code : `${location.code} (${warehouse})`;
  };
  const searching = locations.isFetching || term.toUpperCase() !== debounced;
  // old options must not be picked for a newly typed code
  const found = searching && term ? [] : (locations.data?.content ?? []);

  return (
    <FilterSelect
      label="Location"
      allLabel="All locations"
      nothingFound="No location code starts like this"
      value={locationId}
      valueLabel={chosen && name(chosen)}
      options={found.map((l) => ({ value: l.id, label: name(l) }))}
      onTerm={setTerm}
      onChange={(value) => onChange({ locationId: value })}
      more={(locations.data?.page.totalElements ?? 0) > found.length && !searching}
      searching={searching}
      error={locations.error}
      onRetry={() => void locations.refetch()}
    />
  );
}

export function ProductFilter({
  values,
  onChange,
  allLabel = 'All products',
}: Props & { allLabel?: string }) {
  const { productId, sellerId } = values;
  const [term, setTerm] = useState('');
  const [debounced] = useDebouncedValue(term, 300);
  const products = useProducts({
    page: 0,
    size: MAX_PAGE_SIZE,
    sort: ['name,asc'],
    q: debounced || undefined,
    sellerId,
  });
  const chosen = useProduct(productId ?? '').data;
  const name = (p: { sku: string; name: string }) => `${p.sku} · ${p.name}`;
  const searching = products.isFetching || term !== debounced;
  const found = searching && term ? [] : (products.data?.content ?? []);

  return (
    <FilterSelect
      label="Product"
      allLabel={allLabel}
      nothingFound="No product matches"
      value={productId}
      valueLabel={chosen && name(chosen)}
      options={found.map((p) => ({ value: p.id, label: name(p) }))}
      onTerm={setTerm}
      onChange={(value) => onChange({ productId: value })}
      more={(products.data?.page.totalElements ?? 0) > found.length && !searching}
      searching={searching}
      error={products.error}
      onRetry={() => void products.refetch()}
    />
  );
}

/** Warehouse, location, product and seller, shared by the two staff lists. */
export function StaffStockFilters({ values, onChange }: Props) {
  const warehouses = useWarehouseList();
  return (
    <>
      <Select
        label="Warehouse"
        allowDeselect={false}
        data={[
          { value: ALL, label: 'All warehouses' },
          ...(warehouses.data ?? []).map((w) => ({ value: w.id, label: `${w.code} - ${w.name}` })),
        ]}
        value={values.warehouseId ?? ALL}
        // a location belongs to one warehouse
        onChange={(value) => onChange({ warehouseId: value || undefined, locationId: undefined })}
      />
      <LocationFilter values={values} onChange={onChange} />
      <ProductFilter values={values} onChange={onChange} />
      <SearchInput
        label="Seller ID"
        value={values.sellerId}
        onChange={(value) => onChange({ sellerId: value })}
        validate={(value) => (isUuid(value) ? undefined : 'Enter a complete seller ID')}
      />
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
    </>
  );
}
