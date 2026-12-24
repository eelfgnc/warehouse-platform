import type { components } from '../api/generated/inbound-service';

export type Shipment = components['schemas']['ShipmentResponse'];
export type ShipmentSummary = components['schemas']['ShipmentSummaryResponse'];
export type ShipmentStatus = Shipment['status'];
export type ShipmentLine = components['schemas']['ShipmentLine'];
export type ShipmentPackage = components['schemas']['ShipmentPackage'];
export type ShipmentInput = components['schemas']['CreateShipmentRequest'];
