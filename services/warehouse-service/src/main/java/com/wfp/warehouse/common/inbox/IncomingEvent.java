package com.wfp.warehouse.common.inbox;

import java.time.Instant;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** The parts of a consumed CloudEvent a handler needs. Tolerant reader: unknown attributes are ignored. */
public record IncomingEvent(UUID id, String type, String subject, Instant time, UUID sellerId, String traceparent,
                            JsonNode data) {
}
