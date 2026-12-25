package com.wfp.inventory.quarantine;

import java.time.Instant;
import java.util.UUID;

/** A lot that is being created from one rejected inspection line. */
record NewLot(UUID id, String lotNumber, InspectionCompleted inspection, InspectionCompleted.Line line,
              QuarantineLotRepository.Location location, Instant createdAt) {
}
