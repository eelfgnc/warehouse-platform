import { useQuery } from '@tanstack/react-query';
import { useMemo } from 'react';
import { useAuth } from 'react-oidc-context';
import { createApiClient } from '../api/client';
import type { paths } from '../api/generated/inventory-service';
import { unwrap } from '../api/problem';
import type { StockListQuery, UnitListQuery } from './types';

function useInventoryApi() {
  const token = useAuth().user?.access_token;
  // The generated paths already contain /api/v1.
  return useMemo(() => createApiClient<paths>(() => token, window.location.origin), [token]);
}

/** UC-INVENTORY-001, list. */
export function useStockSummaries(query: StockListQuery) {
  const api = useInventoryApi();
  return useQuery({
    queryKey: ['stock-summaries', 'list', query],
    queryFn: async ({ signal }) =>
      unwrap(await api.GET('/api/v1/stock-summaries', { params: { query }, signal })),
    placeholderData: (previous) => previous,
  });
}

/** UC-INVENTORY-001, one product. Not read while no product is chosen. */
export function useStockSummary(productId: string | undefined) {
  const api = useInventoryApi();
  return useQuery({
    queryKey: ['stock-summaries', 'detail', productId],
    enabled: productId !== undefined,
    queryFn: async ({ signal }) =>
      unwrap(
        await api.GET('/api/v1/stock-summaries/{productId}', {
          params: { path: { productId: productId ?? '' } },
          signal,
        }),
      ),
  });
}

/** UC-INVENTORY-002, list. */
export function useUnits(query: UnitListQuery) {
  const api = useInventoryApi();
  return useQuery({
    queryKey: ['inventory-units', 'list', query],
    queryFn: async ({ signal }) =>
      unwrap(await api.GET('/api/v1/inventory-units', { params: { query }, signal })),
    placeholderData: (previous) => previous,
  });
}

/** UC-INVENTORY-002, detail with the status history. */
export function useUnit(unitId: string) {
  const api = useInventoryApi();
  return useQuery({
    queryKey: ['inventory-units', 'detail', unitId],
    queryFn: async ({ signal }) =>
      unwrap(
        await api.GET('/api/v1/inventory-units/{unitId}', {
          params: { path: { unitId } },
          signal,
        }),
      ),
  });
}
