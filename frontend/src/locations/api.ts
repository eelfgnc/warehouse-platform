import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useMemo } from 'react';
import { useAuth } from 'react-oidc-context';
import { createApiClient } from '../api/client';
import type { paths } from '../api/generated/warehouse-service';
import { unwrap } from '../api/problem';
import type { Location, LocationAction, LocationInput, LocationType } from './types';

export interface LocationQuery {
  page: number;
  size: number;
  sort: string[];
  warehouseId?: string;
  type?: LocationType[];
  q?: string;
  active?: boolean;
}

const keys = {
  all: ['locations'] as const,
  list: (query: LocationQuery) => ['locations', 'list', query] as const,
  detail: (id: string) => ['locations', 'detail', id] as const,
};

function useLocationApi() {
  const token = useAuth().user?.access_token;
  // The generated paths already contain /api/v1.
  return useMemo(() => createApiClient<paths>(() => token, window.location.origin), [token]);
}

/** UC-WAREHOUSE-007 */
export function useLocations(query: LocationQuery) {
  const api = useLocationApi();
  return useQuery({
    queryKey: keys.list(query),
    queryFn: async ({ signal }) =>
      unwrap(await api.GET('/api/v1/locations', { params: { query }, signal })),
    placeholderData: (previous) => previous,
  });
}

export function useLocationDetail(id: string) {
  const api = useLocationApi();
  return useQuery({
    queryKey: keys.detail(id),
    queryFn: async ({ signal }) =>
      unwrap(
        await api.GET('/api/v1/locations/{locationId}', {
          params: { path: { locationId: id } },
          signal,
        }),
      ),
  });
}

/**
 * Shows the returned location at once. After a failure the state shown may be outdated (changed by
 * someone else, or by this very request whose answer was lost), so it is loaded again.
 */
function useLocationCache() {
  const client = useQueryClient();
  const reload = () => void client.invalidateQueries({ queryKey: keys.all });
  return {
    onSuccess: async (location: Location) => {
      await client.cancelQueries({ queryKey: keys.all });
      client.setQueryData(keys.detail(location.id), location);
      reload();
    },
    onError: reload,
  };
}

/** UC-WAREHOUSE-006 */
export function useCreateLocation() {
  const api = useLocationApi();
  return useMutation({
    mutationFn: async ({ input, key }: { input: LocationInput; key: string }) =>
      unwrap(
        await api.POST('/api/v1/locations', {
          params: { header: { 'Idempotency-Key': key } },
          body: input,
        }),
      ),
    ...useLocationCache(),
  });
}

/** UC-WAREHOUSE-008 */
export function useUpdateLocation(id: string) {
  const api = useLocationApi();
  return useMutation({
    mutationFn: async ({ input, version }: { input: LocationInput; version: number }) =>
      unwrap(
        await api.PUT('/api/v1/locations/{locationId}', {
          params: { path: { locationId: id } },
          body: { code: input.code, type: input.type, version },
        }),
      ),
    ...useLocationCache(),
  });
}

/** UC-WAREHOUSE-009 */
export function useLocationAction() {
  const api = useLocationApi();
  return useMutation({
    mutationFn: async ({ location, action }: { location: Location; action: LocationAction }) =>
      unwrap(
        await api.POST(`/api/v1/locations/{locationId}/${action}`, {
          params: { path: { locationId: location.id } },
          body: { version: location.version },
        }),
      ),
    ...useLocationCache(),
  });
}
