import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useMemo } from 'react';
import { useAuth } from 'react-oidc-context';
import { createApiClient } from '../api/client';
import type { paths } from '../api/generated/inventory-service';
import type { paths as warehousePaths } from '../api/generated/warehouse-service';
import { MAX_PAGE_SIZE } from '../api/paging';
import { unwrap } from '../api/problem';
import type { MoveInput, StockMoveQuery } from './types';

function useApi<Paths extends object>() {
  const token = useAuth().user?.access_token;
  // The generated paths already contain /api/v1.
  return useMemo(() => createApiClient<Paths>(() => token, window.location.origin), [token]);
}

export function useStockMoves(query: StockMoveQuery) {
  const api = useApi<paths>();
  return useQuery({
    queryKey: ['stock-moves', 'list', query],
    queryFn: async ({ signal }) =>
      unwrap(await api.GET('/api/v1/stock-moves', { params: { query }, signal })),
    placeholderData: (previous) => previous,
  });
}

export function useStockMove(moveId: string) {
  const api = useApi<paths>();
  return useQuery({
    queryKey: ['stock-moves', 'detail', moveId],
    queryFn: async ({ signal }) =>
      unwrap(
        await api.GET('/api/v1/stock-moves/{moveId}', { params: { path: { moveId } }, signal }),
      ),
  });
}

/** After a move, a refused one or a lost answer: what the screens show may be outdated. */
export function useReloadStock() {
  const client = useQueryClient();
  return () => {
    for (const key of ['stock-items', 'inventory-units', 'stock-moves']) {
      void client.invalidateQueries({ queryKey: [key] });
    }
  };
}

export function useCreateStockMove() {
  const api = useApi<paths>();
  return useMutation({
    mutationFn: async ({ input, key }: { input: MoveInput; key: string }) =>
      unwrap(
        await api.POST('/api/v1/stock-moves', {
          params: { header: { 'Idempotency-Key': key } },
          body: input,
        }),
      ),
  });
}

/**
 * The barcodes of the reserved units at a location. A refusal with `RESERVED_STOCK_PROTECTED` does
 * not say which of the sent units is reserved, so this is how their rows are found.
 */
export function useReservedBarcodes() {
  const api = useApi<paths>();
  return async (productId: string, locationId: string): Promise<Set<string>> => {
    const barcodes = new Set<string>();
    for (let page = 0, pages = 1; page < pages; page++) {
      const query = {
        productId,
        locationId,
        status: ['RESERVED' as const],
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

/**
 * The location of a warehouse with exactly this code, of any type and state, so that a refused code
 * can be explained. Undefined if there is none.
 */
export function useFindLocation(warehouseId: string) {
  const api = useApi<warehousePaths>();
  return async (code: string) => {
    // a code sorts before every longer one that starts with it, so it is on the first page
    const query = { warehouseId, q: code, page: 0, size: MAX_PAGE_SIZE, sort: ['code,asc'] };
    const answer = unwrap(await api.GET('/api/v1/locations', { params: { query } }));
    return answer.content.find((l) => l.code.toUpperCase() === code.toUpperCase());
  };
}
