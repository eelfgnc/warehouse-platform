import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useMemo } from 'react';
import { useAuth } from 'react-oidc-context';
import { createApiClient } from '../api/client';
import type { operations, paths } from '../api/generated/inbound-service';
import { unwrap } from '../api/problem';
import type {
  InspectionInput,
  PutAwayInput,
  ReceiptInput,
  StaffCancelInput,
  StaffShipment,
} from './types';

export type StaffShipmentListQuery = NonNullable<
  operations['listStaffInboundShipments']['parameters']['query']
>;

const keys = {
  lists: ['inbound-shipments', 'ops', 'list'] as const,
  list: (query: StaffShipmentListQuery) => ['inbound-shipments', 'ops', 'list', query] as const,
  detail: (id: string) => ['inbound-shipments', 'ops', 'detail', id] as const,
};

function useInboundApi() {
  const token = useAuth().user?.access_token;
  // The generated paths already contain /api/v1.
  return useMemo(() => createApiClient<paths>(() => token, window.location.origin), [token]);
}

/** UC-INBOUND-007, list. */
export function useStaffShipments(query: StaffShipmentListQuery) {
  const api = useInboundApi();
  return useQuery({
    queryKey: keys.list(query),
    queryFn: async ({ signal }) =>
      unwrap(await api.GET('/api/v1/ops/inbound-shipments', { params: { query }, signal })),
    placeholderData: (previous) => previous,
  });
}

/** UC-INBOUND-007, detail. */
export function useStaffShipment(id: string) {
  const api = useInboundApi();
  return useQuery({
    queryKey: keys.detail(id),
    queryFn: async ({ signal }) =>
      unwrap(
        await api.GET('/api/v1/ops/inbound-shipments/{shipmentId}', {
          params: { path: { shipmentId: id } },
          signal,
        }),
      ),
  });
}

/**
 * Shows the returned shipment at once. After a failure the state shown may be outdated (changed by
 * someone else, or by this very request whose answer was lost), so it is read again.
 */
function useStaffShipmentCache(id: string) {
  const client = useQueryClient();
  return {
    onSuccess: async (shipment: StaffShipment) => {
      // a read that is still running may carry the state before this change
      await client.cancelQueries({ queryKey: keys.detail(shipment.id) });
      client.setQueryData(keys.detail(shipment.id), shipment);
      void client.invalidateQueries({ queryKey: keys.lists });
    },
    onError: () => {
      void client.invalidateQueries({ queryKey: keys.detail(id) });
      void client.invalidateQueries({ queryKey: keys.lists });
    },
  };
}

/** UC-INBOUND-008. The key belongs to one content, see `ReceiptForm`. */
export function useReceiveShipment(id: string) {
  const api = useInboundApi();
  return useMutation({
    mutationFn: async ({ input, key }: { input: ReceiptInput; key: string }) =>
      unwrap(
        await api.POST('/api/v1/ops/inbound-shipments/{shipmentId}/receive', {
          params: { path: { shipmentId: id }, header: { 'Idempotency-Key': key } },
          body: input,
        }),
      ),
    ...useStaffShipmentCache(id),
  });
}

/** UC-INBOUND-009. The key belongs to one content, see `InspectionForm`. */
export function useInspectShipment(id: string) {
  const api = useInboundApi();
  return useMutation({
    mutationFn: async ({ input, key }: { input: InspectionInput; key: string }) =>
      unwrap(
        await api.POST('/api/v1/ops/inbound-shipments/{shipmentId}/inspect', {
          params: { path: { shipmentId: id }, header: { 'Idempotency-Key': key } },
          body: input,
        }),
      ),
    ...useStaffShipmentCache(id),
  });
}

/** UC-INBOUND-010. The key belongs to one attempt, see `PutAwayForm`. */
export function usePutAway(id: string) {
  const api = useInboundApi();
  const client = useQueryClient();
  const cache = useStaffShipmentCache(id);
  return useMutation({
    mutationFn: async ({ input, key }: { input: PutAwayInput; key: string }) =>
      unwrap(
        await api.POST('/api/v1/ops/inbound-shipments/{shipmentId}/put-aways', {
          params: { path: { shipmentId: id }, header: { 'Idempotency-Key': key } },
          body: input,
        }),
      ),
    onError: cache.onError,
    onSuccess: async (shipment) => {
      await cache.onSuccess(shipment);
      // a replayed answer is as old as the first attempt, and others may have put away since
      void client.invalidateQueries({ queryKey: keys.detail(id) });
    },
  });
}

/** UC-INBOUND-005 */
export function useStaffCancelShipment(id: string) {
  const api = useInboundApi();
  return useMutation({
    mutationFn: async (body: StaffCancelInput) =>
      unwrap(
        await api.POST('/api/v1/ops/inbound-shipments/{shipmentId}/cancel', {
          params: { path: { shipmentId: id } },
          body,
        }),
      ),
    ...useStaffShipmentCache(id),
  });
}
