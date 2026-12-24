import type { components } from '../api/generated/warehouse-service';

export type StaffSummary = components['schemas']['StaffMemberSummaryResponse'];
export type StaffMember = components['schemas']['StaffMemberResponse'];
export type StaffInput = components['schemas']['CreateStaffMemberRequest'];
export type StaffUpdate = components['schemas']['UpdateStaffMemberRequest'];
export type StaffMembership = components['schemas']['ReplaceStaffWarehousesRequest'];
export type StaffRole = StaffSummary['role'];
export type StaffStatus = StaffSummary['status'];
export type SyncStatus = StaffSummary['keycloakSyncStatus'];
/** The answer of a creation without the one-time password: the only form that may be cached. */
export type CreatedStaff = Omit<
  components['schemas']['StaffMemberCreatedResponse'],
  'temporaryPassword'
>;
