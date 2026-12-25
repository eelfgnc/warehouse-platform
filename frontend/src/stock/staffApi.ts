import { useQuery } from '@tanstack/react-query';
import { useMemo } from 'react';
import { useAuth } from 'react-oidc-context';
import { createApiClient } from '../api/client';
import type { paths } from '../api/generated/inventory-service';
import { unwrap } from '../api/problem';
import type { StaffStockItemQuery, StaffUnitListQuery } from './staffTypes';

function useInventoryApi() {
  const token = useAuth().user?.access_token;
  // The generated paths already contain /api/v1.
  return useMemo(() => createApiClient<paths>(() => token, window.location.origin), [token]);
}

/** UC-INVENTORY-003, stock items per product and location. */
export function useStaffStockItems(query: StaffStockItemQuery) {
  const api = useInventoryApi();
  return useQuery({
    queryKey: ['stock-items', 'list', query],
    queryFn: async ({ signal }) =>
      unwrap(await api.GET('/api/v1/stock-items', { params: { query }, signal })),
    placeholderData: (previous) => previous,
  });
}

/**
 * UC-INVENTORY-003, units. After a scan nothing old may be shown: neither the previous unit while
 * the next one is loading, nor a remembered place of a unit that may have moved since.
 */
export function useStaffUnits(query: StaffUnitListQuery) {
  const api = useInventoryApi();
  return useQuery({
    queryKey: ['inventory-units', 'ops', 'list', query],
    queryFn: async ({ signal }) =>
      unwrap(await api.GET('/api/v1/ops/inventory-units', { params: { query }, signal })),
    placeholderData: (previous, previousQuery) => {
      const before = previousQuery?.queryKey[3] as StaffUnitListQuery | undefined;
      return before?.barcode === query.barcode ? previous : undefined;
    },
    gcTime: query.barcode ? 0 : undefined,
  });
}

/** UC-INVENTORY-003, one unit with its history. */
export function useStaffUnit(unitId: string) {
  const api = useInventoryApi();
  return useQuery({
    queryKey: ['inventory-units', 'ops', 'detail', unitId],
    queryFn: async ({ signal }) =>
      unwrap(
        await api.GET('/api/v1/ops/inventory-units/{unitId}', {
          params: { path: { unitId } },
          signal,
        }),
      ),
  });
}
