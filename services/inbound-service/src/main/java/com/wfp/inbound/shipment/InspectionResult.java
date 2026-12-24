package com.wfp.inbound.shipment;

import java.util.List;
import java.util.UUID;

/**
 * The checked outcome of inspecting one line.
 *
 * @param units one per received unit of a serialized product, in label order; empty for other products
 */
record InspectionResult(int accepted, int rejected, List<Rejection> rejections, List<UUID> attachmentIds,
                        List<Unit> units) {

    record Rejection(RejectionReason reasonCode, int quantity, String note) {
    }

    record Unit(UnitOutcome outcome, String manufacturerSerial, RejectionReason reasonCode) {
    }
}
