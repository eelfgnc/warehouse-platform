package com.wfp.attachment.attachment;

import com.wfp.attachment.common.inbox.IncomingEvent;
import com.wfp.attachment.common.util.Ids;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * UC-ATTACHMENT-005: links the attachments a business record references, in the transaction of the inbox row. Every
 * reference is kept; the first one is derived from {@code linked_at}, so the order of arrival does not matter. An ID
 * that cannot be linked is logged and counted, not dead-lettered (E1): a retry would not change it. A system action,
 * not audited (BR-5).
 */
@Component
@Slf4j
@RequiredArgsConstructor
class AttachmentLinker {

    static final String REJECTED_METRIC = "attachment.link.rejected";

    private final AttachmentRepository attachments;
    private final JdbcClient jdbc;
    private final MeterRegistry meters;
    private final Clock clock;

    /** @param linkedAt the business time of the record (inspected, packed or created at) */
    @Transactional(propagation = Propagation.MANDATORY)
    public void link(IncomingEvent event, ResourceType resourceType, UUID resourceId, UUID sellerId,
                     Collection<UUID> attachmentIds, Instant linkedAt) {
        Set<UUID> ids = new LinkedHashSet<>(attachmentIds);
        if (ids.isEmpty()) {
            return;
        }
        Map<UUID, Attachment> found = attachments.findAllForUpdate(ids).stream()
                .collect(Collectors.toMap(Attachment::getId, Function.identity()));
        for (UUID id : ids) {
            Attachment attachment = found.get(id);
            String rejection = rejection(attachment, sellerId);
            if (rejection != null) {
                log.warn("Event {} ({}): attachment {} is not linked: {}", event.id(), event.type(), id, rejection);
                meters.counter(REJECTED_METRIC, "reason", rejection).increment();
                continue;
            }
            jdbc.sql("""
                    INSERT INTO attachment_reference (id, attachment_id, seller_id, resource_type, resource_id,
                        source_event_id, source_event_type, linked_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT (attachment_id, resource_type, resource_id) DO NOTHING
                    """)
                    .params(Ids.newId(), id, sellerId, resourceType.name(), resourceId, event.id(), event.type(),
                            Timestamp.from(linkedAt))
                    .update();
            if (attachment.getStatus() == AttachmentStatus.UPLOADED) {
                attachment.markLinked(linkedAt, clock.instant());
            }
        }
    }

    /** @return why the attachment cannot be linked for this seller, null if it can */
    private static String rejection(Attachment attachment, UUID sellerId) {
        if (attachment == null) {
            return "unknown";
        }
        if (!attachment.getSellerId().equals(sellerId)) {
            return "seller_mismatch";
        }
        return switch (attachment.getStatus()) {
            case UPLOADING -> "uploading";
            case DELETED -> "deleted";
            case UPLOADED, LINKED -> null;
        };
    }

    enum ResourceType { INBOUND_SHIPMENT, FULFILLMENT_ORDER, QUARANTINE_LOT }
}
