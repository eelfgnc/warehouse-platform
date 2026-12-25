import type { components, operations } from '../api/generated/warehouse-service';

export type TaskSummary = components['schemas']['TaskSummaryResponse'];
export type Task = components['schemas']['TaskResponse'];
export type TaskType = Task['type'];
export type TaskStatus = Task['status'];
export type TaskSource = components['schemas']['TaskSourceResponse'];
export type TaskAssignment = components['schemas']['TaskAssignmentResponse'];
export type AssignInput = components['schemas']['AssignTaskRequest'];
export type TaskListQuery = NonNullable<operations['listTasks']['parameters']['query']>;
