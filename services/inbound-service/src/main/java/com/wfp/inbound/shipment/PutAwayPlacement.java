package com.wfp.inbound.shipment;

import java.util.List;
import java.util.UUID;

/**
 * A checked item of a put away.
 *
 * @param units the placed units in the order of the request; empty for a QUANTITY line
 */
record PutAwayPlacement(InboundShipmentLine line, UUID locationId, int quantity, List<InboundUnit> units) {
}
