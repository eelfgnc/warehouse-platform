import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useMemo } from 'react';
import { useAuth } from 'react-oidc-context';
import { createApiClient } from '../api/client';
import type { paths } from '../api/generated/warehouse-service';
import { ApiError, unwrap } from '../api/problem';
import type {
  CreatedStaff,
  StaffInput,
  StaffMember,
  StaffMembership,
  StaffRole,
  StaffStatus,
  StaffUpdate,
} from './types';

export interface StaffQuery {
  page: number;
  size: number;
  sort: string[];
  role?: StaffRole[];
  status?: StaffStatus[];
  warehouseId?: string;
  q?: string;
}

const keys = {
  all: ['staff'] as const,
  list: (query: StaffQuery) => ['staff', 'list', query] as const,
  detail: (id: string) => ['staff', 'detail', id] as const,
};

function useStaffApi() {
  const token = useAuth().user?.access_token;
  // The generated paths already contain /api/v1.
  return useMemo(() => createApiClient<paths>(() => token, window.location.origin), [token]);
}

/** UC-WAREHOUSE-011 */
export function useStaffList(query: StaffQuery) {
  const api = useStaffApi();
  return useQuery({
    queryKey: keys.list(query),
    queryFn: async ({ signal }) =>
      unwrap(await api.GET('/api/v1/staff-members', { params: { query }, signal })),
    placeholderData: (previous) => previous,
  });
}

export function useStaffMember(id: string) {
  const api = useStaffApi();
  return useQuery({
    queryKey: keys.detail(id),
    queryFn: async ({ signal }) =>
      unwrap(
        await api.GET('/api/v1/staff-members/{staffMemberId}', {
          params: { path: { staffMemberId: id } },
          signal,
        }),
      ),
  });
}

/**
 * Receives a one-time password. It is handed over this way so that it never becomes part of the data
 * of a mutation, which TanStack Query keeps in its cache (UC-WAREHOUSE-010 BR-4, 015 BR-1).
 */
type TakePassword = (password: string) => void;

/** For requests whose answer can carry a password. */
async function withoutLeaking<T>(request: () => Promise<T>): Promise<T> {
  try {
    return await request();
  } catch (error) {
    if (error instanceof ApiError) throw error;
    // the message of a parse error can quote the answer, and with it the password: no `cause`
    // eslint-disable-next-line preserve-caught-error
    throw new TypeError('The answer could not be read');
  }
}

export interface CreateStaffVariables {
  input: StaffInput;
  key: string;
  takePassword: TakePassword;
}

/** UC-WAREHOUSE-010 */
export function useCreateStaffMember() {
  const api = useStaffApi();
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ input, key, takePassword }: CreateStaffVariables): Promise<CreatedStaff> =>
      withoutLeaking(async () => {
        const { temporaryPassword, ...member } = unwrap(
          await api.POST('/api/v1/staff-members', {
            params: { header: { 'Idempotency-Key': key } },
            body: input,
          }),
        );
        if (temporaryPassword) takePassword(temporaryPassword);
        return member;
      }),
    // also after a failure: the member may have been saved all the same
    onSettled: () => void client.invalidateQueries({ queryKey: keys.all }),
  });
}

/** Shows the returned member at once. After a failure the one shown may be outdated. */
function useStaffChange(id: string) {
  const client = useQueryClient();
  return {
    onSuccess: async (member: StaffMember) => {
      // an answer still on its way was read before the change and must not replace it
      await client.cancelQueries({ queryKey: keys.detail(id) });
      client.setQueryData(keys.detail(id), member);
      void client.invalidateQueries({ queryKey: keys.all });
    },
    onError: () => void client.invalidateQueries({ queryKey: keys.all }),
  };
}

/** UC-WAREHOUSE-012 */
export function useUpdateStaffMember(id: string) {
  const api = useStaffApi();
  return useMutation({
    mutationFn: async (body: StaffUpdate) =>
      unwrap(
        await api.PUT('/api/v1/staff-members/{staffMemberId}', {
          params: { path: { staffMemberId: id } },
          body,
        }),
      ),
    ...useStaffChange(id),
  });
}

/** UC-WAREHOUSE-013 */
export function useReplaceStaffWarehouses(id: string) {
  const api = useStaffApi();
  return useMutation({
    mutationFn: async (body: StaffMembership) =>
      unwrap(
        await api.PUT('/api/v1/staff-members/{staffMemberId}/warehouses', {
          params: { path: { staffMemberId: id } },
          body,
        }),
      ),
    ...useStaffChange(id),
  });
}

/** UC-WAREHOUSE-014 */
export function useSetStaffActive(id: string, active: boolean) {
  const api = useStaffApi();
  return useMutation({
    mutationFn: async ({ version, key }: { version: number; key: string }) =>
      unwrap(
        await api.POST(
          active
            ? '/api/v1/staff-members/{staffMemberId}/reactivate'
            : '/api/v1/staff-members/{staffMemberId}/deactivate',
          {
            params: { path: { staffMemberId: id }, header: { 'Idempotency-Key': key } },
            body: { version },
          },
        ),
      ),
    ...useStaffChange(id),
  });
}

export interface SecretVariables {
  key: string;
  takePassword: TakePassword;
}

/** UC-WAREHOUSE-015 */
export function useResetPassword(id: string) {
  const api = useStaffApi();
  return useMutation({
    mutationFn: ({ key, takePassword }: SecretVariables) =>
      withoutLeaking(async () => {
        const { temporaryPassword, staffMemberId } = unwrap(
          await api.POST('/api/v1/staff-members/{staffMemberId}/reset-password', {
            params: { path: { staffMemberId: id }, header: { 'Idempotency-Key': key } },
          }),
        );
        if (temporaryPassword) takePassword(temporaryPassword);
        return { staffMemberId };
      }),
  });
}

/** UC-WAREHOUSE-016 */
export function useRetryStaffProvisioning(id: string) {
  const api = useStaffApi();
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ key, takePassword }: SecretVariables): Promise<CreatedStaff> =>
      withoutLeaking(async () => {
        const { temporaryPassword, ...member } = unwrap(
          await api.POST('/api/v1/staff-members/{staffMemberId}/retry-provisioning', {
            params: { path: { staffMemberId: id }, header: { 'Idempotency-Key': key } },
          }),
        );
        if (temporaryPassword) takePassword(temporaryPassword);
        return member;
      }),
    onSettled: () => void client.invalidateQueries({ queryKey: keys.all }),
  });
}
