import { useQuery } from '@tanstack/react-query';
import { useMemo } from 'react';
import { useAuth } from 'react-oidc-context';
import { createApiClient } from '../api/client';
import type { operations, paths } from '../api/generated/inbound-service';
import { unwrap } from '../api/problem';

export type ShipmentListQuery = NonNullable<
  operations['listInboundShipments']['parameters']['query']
>;

const keys = {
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
