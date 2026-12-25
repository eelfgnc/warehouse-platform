import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useMemo } from 'react';
import { useAuth } from 'react-oidc-context';
import { createApiClient } from '../api/client';
import { MAX_PAGE_SIZE } from '../api/paging';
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
  quarantine: (warehouseId: string) => ['locations', 'quarantine', warehouseId] as const,
  storage: (warehouseId: string, q: string) => ['locations', 'storage', warehouseId, q] as const,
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

/** The places for rejected goods of one warehouse (UC-INBOUND-009). They are few: all are loaded. */
export function useQuarantineLocations(warehouseId: string) {
  const api = useLocationApi();
  return useQuery({
    queryKey: keys.quarantine(warehouseId),
    queryFn: async ({ signal }) => {
      const locations: Location[] = [];
      for (let page = 0, pages = 1; page < pages; page++) {
        const query = {
          warehouseId,
          type: ['QUARANTINE' as const],
          active: true,
          page,
          size: MAX_PAGE_SIZE,
          sort: ['code,asc'],
        };
        const answer = unwrap(await api.GET('/api/v1/locations', { params: { query }, signal }));
        locations.push(...answer.content);
        pages = answer.page.totalPages;
      }
      return locations;
    },
  });
}

/**
 * Where goods can be put away (UC-INBOUND-010). A warehouse may have very many such places, so only
 * the first page of those whose code starts with `q` is loaded.
 */
export function useStorageLocations(warehouseId: string, q: string) {
  const api = useLocationApi();
  return useQuery({
    queryKey: keys.storage(warehouseId, q),
    queryFn: async ({ signal }) => {
      const query = {
        warehouseId,
        type: ['STORAGE' as const],
        active: true,
        q: q || undefined,
        page: 0,
        size: MAX_PAGE_SIZE,
        sort: ['code,asc'],
      };
      return unwrap(await api.GET('/api/v1/locations', { params: { query }, signal }));
    },
    placeholderData: (previous) => previous,
  });
}

/** Reads the locations again, after a server refused one as unusable. */
export function useReloadLocations() {
  const client = useQueryClient();
  return () => void client.invalidateQueries({ queryKey: keys.all });
}

export function useLocationDetail(id: string) {
  const api = useLocationApi();
  return useQuery({
    queryKey: keys.detail(id),
    enabled: id !== '',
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
