package com.wfp.inventory.common.audit;

import com.wfp.inventory.common.outbox.OutboundEvent;
import com.wfp.inventory.common.outbox.OutboxPublisher;
import com.wfp.inventory.common.security.CurrentUser;
import com.wfp.inventory.common.security.CurrentUserProvider;
import com.wfp.inventory.common.util.Timestamps;
import com.wfp.inventory.common.web.CorrelationContext;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records a critical action as {@code audit.AuditRecorded.v1} on topic {@code audit.events} through the
 * outbox, in the caller's transaction (ADR-0015, ADR-0018 decision 2).
 */
@Component
@RequiredArgsConstructor
public class AuditEventPublisher {

    public static final String TOPIC = "audit.events";
    public static final String EVENT_TYPE = "audit.AuditRecorded.v1";
    static final String SYSTEM_ACTOR = "system:inventory-service";

    private final OutboxPublisher outbox;
    private final CurrentUserProvider currentUser;
    private final CorrelationContext correlation;
    private final Clock clock;

    /** Action performed by the authenticated caller. {@code details}: small, no secrets, no needless personal data. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(String action, String resourceType, UUID resourceId, UUID sellerId, Map<String, Object> details) {
        record(action, resourceType, resourceId, sellerId, null, details);
    }

    /** As above, for a resource that belongs to a warehouse (events.md, {@code warehouseId}). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(String action, String resourceType, UUID resourceId, UUID sellerId, UUID warehouseId,
                       Map<String, Object> details) {
        CurrentUser user = currentUser.require();
        publish(user.userId().toString(), List.copyOf(user.roles().stream().sorted().toList()),
                action, resourceType, resourceId, sellerId, warehouseId, details);
    }

    /** Action without a human actor (event handlers, scheduled jobs). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordAsSystem(String action, String resourceType, UUID resourceId, UUID sellerId,
                               Map<String, Object> details) {
        recordAsSystem(action, resourceType, resourceId, sellerId, null, details);
    }

    /** As above, for a resource that belongs to a warehouse (events.md, {@code warehouseId}). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordAsSystem(String action, String resourceType, UUID resourceId, UUID sellerId, UUID warehouseId,
                               Map<String, Object> details) {
        publish(SYSTEM_ACTOR, List.of("SYSTEM"), action, resourceType, resourceId, sellerId, warehouseId, details);
    }

    private void publish(String actorId, List<String> actorRoles, String action, String resourceType,
                         UUID resourceId, UUID sellerId, UUID warehouseId, Map<String, Object> details) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("actorId", actorId);
        data.put("actorRoles", actorRoles);
        if (sellerId != null) {
            data.put("sellerId", sellerId.toString());
        }
        if (warehouseId != null) {
            data.put("warehouseId", warehouseId.toString());
        }
        data.put("action", action);
        data.put("resourceType", resourceType);
        data.put("resourceId", resourceId.toString());
        data.put("occurredAt", Timestamps.format(clock.instant()));
        correlation.traceId().ifPresent(id -> data.put("traceId", id));
        data.put("details", details == null ? Map.of() : details);
        outbox.publish(new OutboundEvent(TOPIC, resourceId.toString(), EVENT_TYPE, resourceId.toString(),
                sellerId, data));
    }
}
