package com.wfp.inventory.quarantine;

import com.wfp.inventory.quarantine.dto.ReturnRecipient;
import java.time.Instant;
import java.util.UUID;

/** A seller's decision; {@code recipient} only for a return. */
record Decision(LotDecision decision, ReturnRecipient recipient, UUID decidedBy, Instant decidedAt) {

    LotStatus status() {
        return decision == LotDecision.DISPOSE ? LotStatus.DISPOSAL_REQUESTED : LotStatus.RETURN_REQUESTED;
    }
}
