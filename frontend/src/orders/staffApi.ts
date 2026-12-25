import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useMemo, useRef } from 'react';
import { useAuth } from 'react-oidc-context';
import { createApiClient } from '../api/client';
import type { paths } from '../api/generated/fulfillment-service';
import { unwrap } from '../api/problem';
import type {
  CorrectTrackingInput,
  PickInput,
  StaffCancelOrderInput,
  StaffOrderListQuery,
} from './staffTypes';

export const keys = {
  lists: ['fulfillment-orders', 'ops', 'list'] as const,
  list: (query: StaffOrderListQuery) => ['fulfillment-orders', 'ops', 'list', query] as const,
  detail: (id: string) => ['fulfillment-orders', 'ops', 'detail', id] as const,
};

export function useFulfillmentApi() {
  const token = useAuth().user?.access_token;
  // The generated paths already contain /api/v1.
  return useMemo(() => createApiClient<paths>(() => token, window.location.origin), [token]);
}

/** UC-FULFILLMENT-009, list. */
export function useStaffOrders(query: StaffOrderListQuery) {
  const api = useFulfillmentApi();
  return useQuery({
    queryKey: keys.list(query),
    queryFn: async ({ signal }) =>
      unwrap(await api.GET('/api/v1/ops/fulfillment-orders', { params: { query }, signal })),
    placeholderData: (previous) => previous,
  });
}

/** UC-FULFILLMENT-009, detail. */
export function useStaffOrder(id: string) {
  const api = useFulfillmentApi();
  return useQuery({
    queryKey: keys.detail(id),
    queryFn: async ({ signal }) =>
      unwrap(
        await api.GET('/api/v1/ops/fulfillment-orders/{orderId}', {
          params: { path: { orderId: id } },
          signal,
        }),
      ),
  });
}

/**
 * The same content keeps its `Idempotency-Key`: repeating a command whose answer was lost gets the
 * first answer back instead of a conflict.
 */
function useContentKeys() {
  const keysByContent = useRef(new Map<string, string>());
  return (body: object) => {
    const content = JSON.stringify(body);
    const key = keysByContent.current.get(content) ?? crypto.randomUUID();
    keysByContent.current.set(content, key);
    return key;
  };
}

/** UC-FULFILLMENT-014. */
export function useCorrectTracking(id: string) {
  const api = useFulfillmentApi();
  const client = useQueryClient();
  const keyFor = useContentKeys();
  return useMutation({
    mutationFn: async (body: CorrectTrackingInput) =>
      unwrap(
        await api.POST('/api/v1/ops/fulfillment-orders/{orderId}/correct-tracking', {
          params: { path: { orderId: id }, header: { 'Idempotency-Key': keyFor(body) } },
          body,
        }),
      ),
    // the lists show neither carrier nor tracking number
    onSuccess: async (order) => {
      // a read that is still running may carry the state before this change
      await client.cancelQueries({ queryKey: keys.detail(order.id) });
      client.setQueryData(keys.detail(order.id), order);
    },
    // the order shown may be outdated: read it again
    onError: () => {
      void client.invalidateQueries({ queryKey: keys.detail(id) });
    },
  });
}

/** UC-FULFILLMENT-003, staff path. */
export function useStaffCancelOrder(id: string) {
  const api = useFulfillmentApi();
  const client = useQueryClient();
  const keyFor = useContentKeys();
  return useMutation({
    mutationFn: async (body: StaffCancelOrderInput) =>
      unwrap(
        await api.POST('/api/v1/ops/fulfillment-orders/{orderId}/cancel', {
          params: { path: { orderId: id }, header: { 'Idempotency-Key': keyFor(body) } },
          body,
        }),
      ),
    onSuccess: async (order) => {
      // a read that is still running may carry the state before this change
      await client.cancelQueries({ queryKey: keys.detail(order.id) });
      client.setQueryData(keys.detail(order.id), order);
      void client.invalidateQueries({ queryKey: keys.lists });
    },
    // the order shown may be outdated: read it again
    onError: () => {
      void client.invalidateQueries({ queryKey: keys.detail(id) });
      void client.invalidateQueries({ queryKey: keys.lists });
    },
  });
}

/** UC-FULFILLMENT-010. The caller keeps the key, to send an unanswered attempt again. */
export function usePickOrder(id: string) {
  const api = useFulfillmentApi();
  const client = useQueryClient();
  return useMutation({
    mutationFn: async ({ input, key }: { input: PickInput; key: string }) =>
      unwrap(
        await api.POST('/api/v1/ops/fulfillment-orders/{orderId}/pick', {
          params: { path: { orderId: id }, header: { 'Idempotency-Key': key } },
          body: input,
        }),
      ),
    onSuccess: async (order) => {
      await client.cancelQueries({ queryKey: keys.detail(order.id) });
      client.setQueryData(keys.detail(order.id), order);
      void client.invalidateQueries({ queryKey: keys.lists });
    },
    // awaited: the next confirmation needs the current version of the order
    onError: () => {
      void client.invalidateQueries({ queryKey: keys.lists });
      return client.invalidateQueries({ queryKey: keys.detail(id) });
    },
  });
}
