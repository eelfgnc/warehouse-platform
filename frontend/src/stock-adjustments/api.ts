import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useMemo } from 'react';
import { useAuth } from 'react-oidc-context';
import { createApiClient } from '../api/client';
import type { paths } from '../api/generated/inventory-service';
import { MAX_PAGE_SIZE } from '../api/paging';
import { unwrap } from '../api/problem';
import { useReloadStock } from '../stock-moves/api';
import type { AdjustmentInput, AdjustmentQuery } from './types';

function useApi() {
  const token = useAuth().user?.access_token;
  // The generated paths already contain /api/v1.
  return useMemo(() => createApiClient<paths>(() => token, window.location.origin), [token]);
}

export function useAdjustments(query: AdjustmentQuery) {
  const api = useApi();
  return useQuery({
    queryKey: ['stock-adjustments', 'list', query],
    queryFn: async ({ signal }) =>
      unwrap(await api.GET('/api/v1/stock-adjustments', { params: { query }, signal })),
    placeholderData: (previous) => previous,
  });
}

export function useAdjustment(adjustmentId: string) {
  const api = useApi();
  return useQuery({
    queryKey: ['stock-adjustments', 'detail', adjustmentId],
    queryFn: async ({ signal }) =>
      unwrap(
        await api.GET('/api/v1/stock-adjustments/{adjustmentId}', {
          params: { path: { adjustmentId } },
          signal,
        }),
      ),
  });
}

/** The quarantine lot a damaged adjustment opened, for its number and what became of it. */
export function useAdjustmentLot(lotId: string) {
  const api = useApi();
  return useQuery({
    queryKey: ['quarantine-lots', 'ops', 'detail', lotId],
    queryFn: async ({ signal }) =>
      unwrap(
        await api.GET('/api/v1/ops/quarantine-lots/{lotId}', {
          params: { path: { lotId } },
          signal,
        }),
      ),
  });
}

/** After an adjustment, a refused one or a lost answer: what the screens show may be outdated. */
export function useReloadAfterAdjustment() {
  const client = useQueryClient();
  const reloadStock = useReloadStock();
  return () => {
    reloadStock();
    void client.invalidateQueries({ queryKey: ['stock-adjustments'] });
  };
}

export function useCreateAdjustment() {
  const api = useApi();
  return useMutation({
    mutationFn: async ({ input, key }: { input: AdjustmentInput; key: string }) =>
      unwrap(
        await api.POST('/api/v1/stock-adjustments', {
          params: { header: { 'Idempotency-Key': key } },
          body: input,
        }),
      ),
  });
}

/**
 * The barcodes of the units written off as lost in a warehouse. A refusal with
 * `UNIT_WAREHOUSE_MISMATCH` does not say which unit was lost elsewhere, so this is how its row is
 * found.
 */
export function useLostBarcodes() {
  const api = useApi();
  return async (productId: string, warehouseId: string): Promise<Set<string>> => {
    const barcodes = new Set<string>();
    for (let page = 0, pages = 1; page < pages; page++) {
      const query = {
        productId,
        warehouseId,
        status: ['LOST' as const],
        page,
        size: MAX_PAGE_SIZE,
      };
      const answer = unwrap(await api.GET('/api/v1/ops/inventory-units', { params: { query } }));
      answer.content.forEach((unit) => barcodes.add(unit.barcode));
      pages = answer.page.totalPages;
    }
    return barcodes;
  };
}
