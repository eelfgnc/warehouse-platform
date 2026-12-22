import type { components } from '../api/generated/seller-service';

export type Application = components['schemas']['ApplicationResponse'];
export type ApplicationSummary = components['schemas']['ApplicationSummaryResponse'];
export type ApplicationStatus = Application['status'];
export type ProvisioningStatus = NonNullable<Application['provisioningStatus']>;
