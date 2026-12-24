package com.wfp.activity.audit;

import com.wfp.activity.audit.dto.AuditRecorded;
import com.wfp.activity.common.inbox.IdempotentConsumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** Consumer of {@code audit.events} (UC-ACTIVITY-001). The inbox row and the audit entry share one transaction. */
@Component
class AuditRecordedListener {

    static final String TOPIC = "audit.events";
    static final String EVENT_TYPE = "audit.AuditRecorded.v1";

    private static final Logger log = LoggerFactory.getLogger(AuditRecordedListener.class);

    private final IdempotentConsumer inbox;
    private final AuditRecordingService service;

    AuditRecordedListener(IdempotentConsumer inbox, AuditRecordingService service) {
        this.inbox = inbox;
        this.service = service;
    }

    @KafkaListener(topics = TOPIC)
    void onMessage(String json) {
        inbox.handle(TOPIC, json, event -> {
            if (EVENT_TYPE.equals(event.type())) {
                service.record(event, inbox.data(event, AuditRecorded.class));
            } else {
                // The topic has a single event type, so this is a producer mistake or a newer version: an entry
                // is missing. The inbox row and this line are its only trace.
                log.warn("Audit event {} of unexpected type {} is not recorded", event.id(), event.type());
            }
        });
    }
}
