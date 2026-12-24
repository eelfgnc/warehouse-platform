import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useMemo } from 'react';
import { useAuth } from 'react-oidc-context';
import { createApiClient } from '../api/client';
import type { operations, paths } from '../api/generated/inbound-service';
import { unwrap } from '../api/problem';
import type { Shipment, ShipmentInput } from './types';

export type ShipmentListQuery = NonNullable<
  operations['listInboundShipments']['parameters']['query']
>;

const keys = {
  lists: ['inbound-shipments', 'list'] as const,
  list: (query: ShipmentListQuery) => ['inbound-shipments', 'list', query] as const,
  detail: (id: string) => ['inbound-shipments', 'detail', id] as const,
};

function useInboundApi() {
  const token = useAuth().user?.access_token;
  // The generated paths already contain /api/v1.
  return useMemo(() => createApiClient<paths>(() => token, window.location.origin), [token]);
}

/** UC-INBOUND-006, list. */
export function useShipments(query: ShipmentListQuery) {
  const api = useInboundApi();
  return useQuery({
    queryKey: keys.list(query),
    queryFn: async ({ signal }) =>
      unwrap(await api.GET('/api/v1/inbound-shipments', { params: { query }, signal })),
    placeholderData: (previous) => previous,
  });
}

/** UC-INBOUND-006, detail. */
export function useShipment(id: string) {
  const api = useInboundApi();
  return useQuery({
    queryKey: keys.detail(id),
    queryFn: async ({ signal }) =>
      unwrap(
        await api.GET('/api/v1/inbound-shipments/{shipmentId}', {
          params: { path: { shipmentId: id } },
          signal,
        }),
      ),
  });
}

/** Puts the returned shipment in the cache and marks the lists as outdated. */
function useStoreShipment() {
  const client = useQueryClient();
  return async (shipment: Shipment) => {
    // a read that is still running may carry the state before this change
    await client.cancelQueries({ queryKey: keys.detail(shipment.id) });
    client.setQueryData(keys.detail(shipment.id), shipment);
    void client.invalidateQueries({ queryKey: keys.lists });
  };
}

/** After a failed command the shipment shown may be outdated (changed by someone else): read it again. */
function useReloadShipment(id: string) {
  const client = useQueryClient();
  return () => void client.invalidateQueries({ queryKey: keys.detail(id) });
}

/** UC-INBOUND-001. The key belongs to one create attempt, see `ShipmentCreatePage`. */
export function useCreateShipment() {
  const api = useInboundApi();
  return useMutation({
    mutationFn: async ({ input, key }: { input: ShipmentInput; key: string }) =>
      unwrap(
        await api.POST('/api/v1/inbound-shipments', {
          params: { header: { 'Idempotency-Key': key } },
          body: input,
        }),
      ),
    onSuccess: useStoreShipment(),
  });
}

/** UC-INBOUND-002 */
export function useUpdateShipment(id: string) {
  const api = useInboundApi();
  return useMutation({
    mutationFn: async ({ input, version }: { input: ShipmentInput; version: number }) =>
      unwrap(
        await api.PUT('/api/v1/inbound-shipments/{shipmentId}', {
          params: { path: { shipmentId: id } },
          body: { ...input, version },
        }),
      ),
    onSuccess: useStoreShipment(),
  });
}

/** UC-INBOUND-003 */
export function useSubmitShipment(id: string) {
  const api = useInboundApi();
  return useMutation({
    mutationFn: async (version: number) =>
      unwrap(
        await api.POST('/api/v1/inbound-shipments/{shipmentId}/submit', {
          params: { path: { shipmentId: id } },
          body: { version },
        }),
      ),
    onSuccess: useStoreShipment(),
    onError: useReloadShipment(id),
  });
}

/** UC-INBOUND-004 */
export function useCancelShipment(id: string) {
  const api = useInboundApi();
  return useMutation({
    mutationFn: async (body: { version: number; reason?: string }) =>
      unwrap(
        await api.POST('/api/v1/inbound-shipments/{shipmentId}/cancel', {
          params: { path: { shipmentId: id } },
          body,
        }),
      ),
    onSuccess: useStoreShipment(),
    onError: useReloadShipment(id),
  });
}
