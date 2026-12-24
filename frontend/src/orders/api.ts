import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useMemo, useRef } from 'react';
import { useAuth } from 'react-oidc-context';
import { createApiClient } from '../api/client';
import type { paths } from '../api/generated/fulfillment-service';
import { unwrap } from '../api/problem';
import type { CancelOrderInput, CreateOrderInput, Order, OrderListQuery } from './types';

const keys = {
  lists: ['fulfillment-orders', 'list'] as const,
  list: (query: OrderListQuery) => ['fulfillment-orders', 'list', query] as const,
  detail: (id: string) => ['fulfillment-orders', 'detail', id] as const,
};

function useFulfillmentApi() {
  const token = useAuth().user?.access_token;
  // The generated paths already contain /api/v1.
  return useMemo(() => createApiClient<paths>(() => token, window.location.origin), [token]);
}

/** UC-FULFILLMENT-002, list. */
export function useOrders(query: OrderListQuery) {
  const api = useFulfillmentApi();
  return useQuery({
    queryKey: keys.list(query),
    queryFn: async ({ signal }) =>
      unwrap(await api.GET('/api/v1/fulfillment-orders', { params: { query }, signal })),
    placeholderData: (previous) => previous,
  });
}

/** UC-FULFILLMENT-002, detail. */
export function useOrder(id: string) {
  const api = useFulfillmentApi();
  return useQuery({
    queryKey: keys.detail(id),
    queryFn: async ({ signal }) =>
      unwrap(
        await api.GET('/api/v1/fulfillment-orders/{orderId}', {
          params: { path: { orderId: id } },
          signal,
        }),
      ),
  });
}

/** Puts the returned order in the cache and marks the lists as outdated. */
function useStoreOrder() {
  const client = useQueryClient();
  return async (order: Order) => {
    // a read that is still running may carry the state before this change
    await client.cancelQueries({ queryKey: keys.detail(order.id) });
    client.setQueryData(keys.detail(order.id), order);
    void client.invalidateQueries({ queryKey: keys.lists });
  };
}

/** After a failed command the order shown may be outdated: read it again. */
function useReloadOrder(id: string) {
  const client = useQueryClient();
  return () => {
    void client.invalidateQueries({ queryKey: keys.detail(id) });
    void client.invalidateQueries({ queryKey: keys.lists });
  };
}

/**
 * One `Idempotency-Key` per command content: repeating a command whose answer was lost gets the
 * first answer back instead of a conflict.
 */
function useCommandKey() {
  const keysByContent = useRef(new Map<string, string>());
  return (body: object) => {
    const content = JSON.stringify(body);
    const key = keysByContent.current.get(content) ?? crypto.randomUUID();
    keysByContent.current.set(content, key);
    return key;
  };
}

/** UC-FULFILLMENT-001 */
export function useCreateOrder() {
  const api = useFulfillmentApi();
  const keyFor = useCommandKey();
  const client = useQueryClient();
  return useMutation({
    mutationFn: async (body: CreateOrderInput) =>
      unwrap(
        await api.POST('/api/v1/fulfillment-orders', {
          params: { header: { 'Idempotency-Key': keyFor(body) } },
          body,
        }),
      ),
    onSuccess: useStoreOrder(),
    // after a lost answer the order may exist all the same
    onError: () => void client.invalidateQueries({ queryKey: keys.lists }),
  });
}

/** UC-FULFILLMENT-003, seller path. */
export function useCancelOrder(id: string) {
  const api = useFulfillmentApi();
  const keyFor = useCommandKey();
  return useMutation({
    mutationFn: async (body: CancelOrderInput) =>
      unwrap(
        await api.POST('/api/v1/fulfillment-orders/{orderId}/cancel', {
          params: { path: { orderId: id }, header: { 'Idempotency-Key': keyFor(body) } },
          body,
        }),
      ),
    onSuccess: useStoreOrder(),
    onError: useReloadOrder(id),
  });
}

/** UC-FULFILLMENT-004 */
export function useRetryReservation(id: string) {
  const api = useFulfillmentApi();
  const keyFor = useCommandKey();
  return useMutation({
    mutationFn: async (version: number) =>
      unwrap(
        await api.POST('/api/v1/fulfillment-orders/{orderId}/retry-reservation', {
          params: { path: { orderId: id }, header: { 'Idempotency-Key': keyFor({ version }) } },
          body: { version },
        }),
      ),
    onSuccess: useStoreOrder(),
    onError: useReloadOrder(id),
  });
}
