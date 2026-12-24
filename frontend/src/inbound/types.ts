import type { components } from '../api/generated/inbound-service';

export type Shipment = components['schemas']['ShipmentResponse'];
export type ShipmentSummary = components['schemas']['ShipmentSummaryResponse'];
export type ShipmentStatus = Shipment['status'];
export type ShipmentLine = components['schemas']['ShipmentLine'];
export type UnitOutcome = components['schemas']['ShipmentUnit']['outcome'];
export type ShipmentPackage = components['schemas']['ShipmentPackage'];
export type ShipmentInput = components['schemas']['CreateShipmentRequest'];

/** The staff view (`/api/v1/ops/...`): the seller view plus warehouse, location and staff data. */
export type StaffShipment = components['schemas']['StaffShipmentResponse'];
export type StaffShipmentSummary = components['schemas']['StaffShipmentSummaryResponse'];
export type StaffShipmentLine = components['schemas']['StaffShipmentLine'];
export type StaffShipmentUnit = components['schemas']['StaffShipmentUnit'];
export type InspectionInput = components['schemas']['InspectShipmentRequest'];
export type RejectionReason = components['schemas']['InspectedRejection']['reasonCode'];
export type PutAwayInput = components['schemas']['PutAwayRequest'];
export type ReceiptInput = components['schemas']['ReceiveShipmentRequest'];
export type PackageFlag = components['schemas']['ReceivedPackageFlags']['flags'][number];
export type StaffCancelInput = components['schemas']['StaffCancelShipmentRequest'];
export type CancelReasonCode = StaffCancelInput['reasonCode'];
