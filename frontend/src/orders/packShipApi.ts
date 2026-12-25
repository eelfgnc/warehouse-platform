import { useMutation, useQueryClient } from '@tanstack/react-query';
import { unwrap } from '../api/problem';
import { keys, useFulfillmentApi } from './staffApi';
import type { PackInput, ShipInput, StaffOrder } from './staffTypes';

/** The caller keeps the key, to send an unanswered attempt again. */
export interface Attempt<Input> {
  input: Input;
  key: string;
}

function useOrderChange<Input>(id: string, post: (attempt: Attempt<Input>) => Promise<StaffOrder>) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: post,
    onSuccess: async (order) => {
      // a read that is still running may carry the state before this change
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

/** UC-FULFILLMENT-011. */
export function usePackOrder(id: string) {
  const api = useFulfillmentApi();
  return useOrderChange<PackInput>(id, async ({ input, key }) =>
    unwrap(
      await api.POST('/api/v1/ops/fulfillment-orders/{orderId}/pack', {
        params: { path: { orderId: id }, header: { 'Idempotency-Key': key } },
        body: input,
      }),
    ),
  );
}

/** UC-FULFILLMENT-012. */
export function useShipOrder(id: string) {
  const api = useFulfillmentApi();
  return useOrderChange<ShipInput>(id, async ({ input, key }) =>
    unwrap(
      await api.POST('/api/v1/ops/fulfillment-orders/{orderId}/ship', {
        params: { path: { orderId: id }, header: { 'Idempotency-Key': key } },
        body: input,
      }),
    ),
  );
}
