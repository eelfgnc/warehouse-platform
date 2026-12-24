package com.wfp.activity.common.inbox;

import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** The parts of a consumed CloudEvent a handler needs. Tolerant reader: unknown attributes are ignored. */
public record IncomingEvent(UUID id, String type, String source, String subject, UUID sellerId, String traceparent, JsonNode data) {
}
