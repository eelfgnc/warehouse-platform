import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useMemo } from 'react';
import { useAuth } from 'react-oidc-context';
import { createApiClient } from '../api/client';
import type { paths } from '../api/generated/inventory-service';
import { MAX_PAGE_SIZE } from '../api/paging';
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

/**
 * UC-INVENTORY-004: the stored threshold of one product with its version, or null. The API has no
 * read for one product, so the list is paged through. Nothing is read for a product that had no
 * threshold in the stock list (`expected`), and the value only changes when it is asked for again:
 * a change from elsewhere must not slip in under what the user is editing.
 */
export function useThreshold(productId: string, expected: boolean) {
  const api = useInventoryApi();
  return useQuery({
    queryKey: ['low-stock-thresholds', productId],
    queryFn: async ({ signal }) => {
      for (let page = 0; ; page++) {
        const result = unwrap(
          await api.GET('/api/v1/low-stock-thresholds', {
            params: { query: { page, size: MAX_PAGE_SIZE, sort: ['sku,asc'] } },
            signal,
          }),
        );
        const found = result.content.find((t) => t.productId === productId);
        if (found) return found;
        if (page + 1 >= result.page.totalPages) return null;
      }
    },
    initialData: expected ? undefined : null,
    staleTime: Infinity,
    gcTime: 0,
  });
}

/** UC-INVENTORY-004: set or change. `version` is required when a threshold exists. */
export function useSaveThreshold(productId: string) {
  const api = useInventoryApi();
  const client = useQueryClient();
  return useMutation({
    mutationFn: async (body: { threshold: number; version?: number }) =>
      unwrap(
        await api.PUT('/api/v1/low-stock-thresholds/{productId}', {
          params: { path: { productId } },
          body,
        }),
      ),
    onSettled: () => void client.invalidateQueries({ queryKey: ['stock-summaries'] }),
  });
}

/** UC-INVENTORY-004: remove. Not versioned (OD-2). */
export function useRemoveThreshold(productId: string) {
  const api = useInventoryApi();
  const client = useQueryClient();
  return useMutation({
    mutationFn: async () => {
      unwrap(
        await api.DELETE('/api/v1/low-stock-thresholds/{productId}', {
          params: { path: { productId } },
        }),
      );
    },
    onSettled: () => void client.invalidateQueries({ queryKey: ['stock-summaries'] }),
  });
}

/** UC-INVENTORY-001: the corrections of a product, newest first (the API takes no sort). */
export function useAdjustments(productId: string, page: number, size: number) {
  const api = useInventoryApi();
  return useQuery({
    queryKey: ['stock-summaries', 'adjustments', productId, page, size],
    queryFn: async ({ signal }) =>
      unwrap(
        await api.GET('/api/v1/stock-summaries/{productId}/adjustments', {
          params: { path: { productId }, query: { page, size } },
          signal,
        }),
      ),
    placeholderData: (previous, query) => (query?.queryKey[2] === productId ? previous : undefined),
  });
}
