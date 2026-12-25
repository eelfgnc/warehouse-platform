import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useMemo, useRef } from 'react';
import { useAuth } from 'react-oidc-context';
import { createApiClient } from '../api/client';
import type { components, paths } from '../api/generated/warehouse-service';
import { unwrap } from '../api/problem';
import type { AssignInput, Task, TaskListQuery } from './types';

/** Tasks are given, taken away and closed by others and by events while a screen is open. */
export const TASK_POLL_MS = 30_000;

const keys = {
  lists: ['tasks', 'list'] as const,
  list: (query: TaskListQuery) => ['tasks', 'list', query] as const,
  detail: (id: string) => ['tasks', 'detail', id] as const,
  assignees: (warehouseId: string | undefined) => ['tasks', 'assignees', warehouseId] as const,
  me: ['tasks', 'me'] as const,
};

function useWarehouseApi() {
  const token = useAuth().user?.access_token;
  // The generated paths already contain /api/v1.
  return useMemo(() => createApiClient<paths>(() => token, window.location.origin), [token]);
}

/** UC-WAREHOUSE-025, list. */
export function useTasks(query: TaskListQuery, enabled = true) {
  const api = useWarehouseApi();
  return useQuery({
    queryKey: keys.list(query),
    queryFn: async ({ signal }) =>
      unwrap(await api.GET('/api/v1/tasks', { params: { query }, signal })),
    placeholderData: (previous) => previous,
    refetchInterval: TASK_POLL_MS,
    enabled,
  });
}

/** UC-WAREHOUSE-025, detail. */
export function useTask(id: string) {
  const api = useWarehouseApi();
  return useQuery({
    queryKey: keys.detail(id),
    queryFn: async ({ signal }) =>
      unwrap(
        await api.GET('/api/v1/tasks/{taskId}', { params: { path: { taskId: id } }, signal }),
      ),
    refetchInterval: TASK_POLL_MS,
  });
}

/** The caller's own staff member. */
export function useOwnStaffMember(enabled: boolean) {
  const api = useWarehouseApi();
  return useQuery({
    queryKey: keys.me,
    queryFn: async ({ signal }) =>
      unwrap(await api.GET('/api/v1/staff-members/me', { signal })),
    enabled,
    staleTime: Infinity,
  });
}

export type Assignee = components['schemas']['StaffMemberSummaryResponse'];
const PAGE_SIZE = 100;

/**
 * The active staff members a task can be given to (UC-WAREHOUSE-027), of one warehouse or of all
 * warehouses the caller sees. All pages are read, so nobody is missing from the choice.
 */
export function useAssignees(warehouseId: string | undefined, enabled: boolean) {
  const api = useWarehouseApi();
  return useQuery({
    queryKey: keys.assignees(warehouseId),
    queryFn: async ({ signal }) => {
      const members: Assignee[] = [];
      for (let page = 0, pages = 1; page < pages; page++) {
        const query = {
          page,
          size: PAGE_SIZE,
          sort: ['lastName,asc'],
          status: ['ACTIVE' as const],
          warehouseId,
        };
        const answer = unwrap(
          await api.GET('/api/v1/staff-members', { params: { query }, signal }),
        );
        members.push(...answer.content);
        pages = answer.page.totalPages;
      }
      return members;
    },
    enabled,
  });
}

/** Shows the returned task at once; after a failure the one shown may be outdated. */
function useTaskChange(id: string) {
  const client = useQueryClient();
  return {
    onSuccess: async (task: Task) => {
      // a read that is still running may carry the state before this change
      await client.cancelQueries({ queryKey: keys.detail(id) });
      client.setQueryData(keys.detail(id), task);
      void client.invalidateQueries({ queryKey: keys.lists });
    },
    onError: () => {
      void client.invalidateQueries({ queryKey: keys.detail(id) });
      void client.invalidateQueries({ queryKey: keys.lists });
      void client.invalidateQueries({ queryKey: ['tasks', 'assignees'] });
    },
  };
}

/**
 * UC-WAREHOUSE-026. No `version` (optional): a second start is then answered with
 * `TASK_ALREADY_STARTED` instead of a general conflict.
 */
export function useStartTask(id: string) {
  const api = useWarehouseApi();
  return useMutation({
    mutationFn: async () =>
      unwrap(
        await api.POST('/api/v1/tasks/{taskId}/start', {
          params: { path: { taskId: id } },
          body: {},
        }),
      ),
    ...useTaskChange(id),
  });
}

/** UC-WAREHOUSE-027. One `Idempotency-Key` per content, so a repeated command is safe. */
export function useAssignTask(id: string) {
  const api = useWarehouseApi();
  const keysByContent = useRef(new Map<string, string>());
  return useMutation({
    mutationFn: async (body: AssignInput) => {
      const content = JSON.stringify(body);
      const key = keysByContent.current.get(content) ?? crypto.randomUUID();
      keysByContent.current.set(content, key);
      return unwrap(
        await api.POST('/api/v1/tasks/{taskId}/assign', {
          params: { path: { taskId: id }, header: { 'Idempotency-Key': key } },
          body,
        }),
      );
    },
    ...useTaskChange(id),
  });
}
