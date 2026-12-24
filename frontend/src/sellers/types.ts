import type { components } from '../api/generated/seller-service';

export type Seller = components['schemas']['SellerResponse'];
export type SellerSummary = components['schemas']['SellerSummaryResponse'];
export type SellerInput = components['schemas']['UpdateSellerRequest'];
export type ProvisioningStatus = Seller['provisioningStatus'];
