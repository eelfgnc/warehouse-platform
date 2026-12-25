import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useMemo } from 'react';
import { useAuth } from 'react-oidc-context';
import { createApiClient } from '../api/client';
import type { paths } from '../api/generated/catalog-service';
import type { PagedModel, PageQuery } from '../api/paging';
import { unwrap } from '../api/problem';
import type { Product, ProductInput, TrackingMode } from './types';

export interface ProductListQuery extends PageQuery {
  q?: string;
  active?: boolean;
  trackingMode?: TrackingMode[];
  sellerId?: string;
}

const keys = {
  all: ['products'] as const,
  list: (query: ProductListQuery) => ['products', 'list', query] as const,
  detail: (id: string) => ['products', 'detail', id] as const,
};

function useCatalogApi() {
  const token = useAuth().user?.access_token;
  // The generated paths already contain /api/v1.
  return useMemo(() => createApiClient<paths>(() => token, window.location.origin), [token]);
}

export function useProducts(query: ProductListQuery) {
  const api = useCatalogApi();
  return useQuery({
    queryKey: keys.list(query),
    queryFn: async ({ signal }) =>
      unwrap(
        await api.GET('/api/v1/products', { params: { query }, signal }),
      ) as PagedModel<Product>,
    placeholderData: (previous) => previous,
  });
}

export function useProduct(id: string) {
  const api = useCatalogApi();
  return useQuery({
    queryKey: keys.detail(id),
    enabled: id !== '',
    queryFn: async ({ signal }) =>
      unwrap(
        await api.GET('/api/v1/products/{productId}', {
          params: { path: { productId: id } },
          signal,
        }),
      ) as Product,
  });
}

/** Puts the returned product in the cache and marks the lists as outdated. */
function useStoreProduct() {
  const client = useQueryClient();
  return (product: Product) => {
    client.setQueryData(keys.detail(product.id), product);
    void client.invalidateQueries({ queryKey: ['products', 'list'] });
  };
}

export function useCreateProduct() {
  const api = useCatalogApi();
  return useMutation({
    mutationFn: async ({ input, key }: { input: ProductInput; key: string }) =>
      unwrap(
        await api.POST('/api/v1/products', {
          params: { header: { 'Idempotency-Key': key } },
          body: input,
        }),
      ) as Product,
    onSuccess: useStoreProduct(),
  });
}

export function useUpdateProduct(id: string) {
  const api = useCatalogApi();
  return useMutation({
    mutationFn: async ({ input, version }: { input: ProductInput; version: number }) =>
      unwrap(
        await api.PUT('/api/v1/products/{productId}', {
          params: { path: { productId: id } },
          body: { ...input, version },
        }),
      ) as Product,
    onSuccess: useStoreProduct(),
  });
}

/** Deactivates an active product and reactivates an inactive one (UC-CATALOG-004). */
export function useToggleProductActive() {
  const api = useCatalogApi();
  const client = useQueryClient();
  return useMutation({
    mutationFn: async (product: Product) => {
      const options = {
        params: { path: { productId: product.id } },
        body: { version: product.version },
      };
      return unwrap(
        product.active
          ? await api.POST('/api/v1/products/{productId}/deactivate', options)
          : await api.POST('/api/v1/products/{productId}/reactivate', options),
      ) as Product;
    },
    onSuccess: useStoreProduct(),
    // the state shown is probably outdated (changed by someone else): load the current one
    onError: (_error, product) =>
      void client.invalidateQueries({ queryKey: keys.detail(product.id) }),
  });
}
