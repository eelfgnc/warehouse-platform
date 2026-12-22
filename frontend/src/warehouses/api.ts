import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useMemo } from 'react';
import { useAuth } from 'react-oidc-context';
import { createApiClient } from '../api/client';
import type { components, paths } from '../api/generated/warehouse-service';
import { unwrap } from '../api/problem';

export type Warehouse = components['schemas']['WarehouseResponse'];
/** `code` is only used when a warehouse is created; it never changes afterwards. */
export type WarehouseInput = Required<components['schemas']['CreateWarehouseRequest']>;
export type WarehouseAction = 'deactivate' | 'reactivate' | 'make-default-for-inbound';

export const WAREHOUSES_PATH = '/admin/warehouses';

const keys = {
  all: ['warehouses'] as const,
  list: (sort: string[] | undefined) => ['warehouses', 'list', sort] as const,
  detail: (id: string) => ['warehouses', 'detail', id] as const,
};
const PAGE_SIZE = 100;

function useWarehouseApi() {
  const token = useAuth().user?.access_token;
  // The generated paths already contain /api/v1.
  return useMemo(() => createApiClient<paths>(() => token, window.location.origin), [token]);
}

/** UC-WAREHOUSE-002. The API has no filter for the status, so all (few) warehouses are loaded. */
export function useWarehouses(sort: string[] | undefined) {
  const api = useWarehouseApi();
  return useQuery({
    queryKey: keys.list(sort),
    queryFn: async ({ signal }) => {
      const warehouses: Warehouse[] = [];
      for (let page = 0, pages = 1; page < pages; page++) {
        const query = { page, size: PAGE_SIZE, sort };
        const answer = unwrap(await api.GET('/api/v1/warehouses', { params: { query }, signal }));
        warehouses.push(...answer.content);
        pages = answer.page.totalPages;
      }
      return warehouses;
    },
    placeholderData: (previous) => previous,
  });
}

export function useWarehouse(id: string) {
  const api = useWarehouseApi();
  return useQuery({
    queryKey: keys.detail(id),
    queryFn: async ({ signal }) =>
      unwrap(
        await api.GET('/api/v1/warehouses/{warehouseId}', {
          params: { path: { warehouseId: id } },
          signal,
        }),
      ),
  });
}

/** Shows the returned warehouse at once and loads the others again: moving the default changes two of them. */
function useStoreWarehouse() {
  const client = useQueryClient();
  return async (warehouse: Warehouse) => {
    await client.cancelQueries({ queryKey: keys.all });
    client.setQueryData(keys.detail(warehouse.id), warehouse);
    void client.invalidateQueries({ queryKey: keys.all });
  };
}

/** UC-WAREHOUSE-001 */
export function useCreateWarehouse() {
  const api = useWarehouseApi();
  return useMutation({
    mutationFn: async ({ input, key }: { input: WarehouseInput; key: string }) =>
      unwrap(
        await api.POST('/api/v1/warehouses', {
          params: { header: { 'Idempotency-Key': key } },
          body: input,
        }),
      ),
    onSuccess: useStoreWarehouse(),
  });
}

/** UC-WAREHOUSE-003 */
export function useUpdateWarehouse(id: string) {
  const api = useWarehouseApi();
  return useMutation({
    mutationFn: async ({ input, version }: { input: WarehouseInput; version: number }) => {
      const { name, address, timeZone, dayStartTime } = input;
      return unwrap(
        await api.PUT('/api/v1/warehouses/{warehouseId}', {
          params: { path: { warehouseId: id } },
          body: { name, address, timeZone, dayStartTime, version },
        }),
      );
    },
    onSuccess: useStoreWarehouse(),
  });
}

/** UC-WAREHOUSE-004, UC-WAREHOUSE-005 */
export function useWarehouseAction() {
  const api = useWarehouseApi();
  const client = useQueryClient();
  return useMutation({
    mutationFn: async ({ warehouse, action }: { warehouse: Warehouse; action: WarehouseAction }) =>
      unwrap(
        await api.POST(`/api/v1/warehouses/{warehouseId}/${action}`, {
          params: { path: { warehouseId: warehouse.id } },
          body: { version: warehouse.version },
        }),
      ),
    onSuccess: useStoreWarehouse(),
    // the state shown is probably outdated (changed by someone else): load the current one
    onError: () => void client.invalidateQueries({ queryKey: keys.all }),
  });
}
