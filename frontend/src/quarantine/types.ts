import type { components, operations } from '../api/generated/inventory-service';

export type Lot = components['schemas']['StaffQuarantineLotResponse'];
export type LotDetail = components['schemas']['StaffQuarantineLotDetailResponse'];
export type LotStatus = Lot['status'];
export type LotDecision = NonNullable<LotDetail['decision']>;
export type LotUnit = components['schemas']['QuarantineLotUnit'];
export type DisposalInput = components['schemas']['RecordDisposalRequest'];
export type LotListQuery = NonNullable<
  operations['listStaffQuarantineLots']['parameters']['query']
>;
