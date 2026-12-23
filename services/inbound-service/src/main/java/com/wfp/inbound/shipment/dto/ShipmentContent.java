package com.wfp.inbound.shipment.dto;

import java.time.LocalDate;
import java.util.List;

/** The part of a draft a seller can edit, the same on create and on edit. */
public interface ShipmentContent {

    List<ShipmentLineRequest> lines();

    List<ShipmentPackageRequest> packages();

    LocalDate expectedArrivalDate();
}
