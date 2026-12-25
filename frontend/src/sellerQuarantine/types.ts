import type { components, operations } from '../api/generated/inventory-service';

export type Lot = components['schemas']['QuarantineLotResponse'];
export type LotDetail = components['schemas']['QuarantineLotDetailResponse'];
export type LotStatus = Lot['status'];
export type LotDecision = NonNullable<LotDetail['decision']>;
export type DecisionInput = components['schemas']['DecideQuarantineLotRequest'];
export type LotListQuery = NonNullable<operations['listQuarantineLots']['parameters']['query']>;
