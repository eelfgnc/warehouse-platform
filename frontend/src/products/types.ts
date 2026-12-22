import type { components } from '../api/generated/catalog-service';

export type Product = components['schemas']['ProductResponse'];
export type TrackingMode = Product['trackingMode'];
export type ProductInput = components['schemas']['CreateProductRequest'];
