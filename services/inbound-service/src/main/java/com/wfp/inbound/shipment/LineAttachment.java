package com.wfp.inbound.shipment;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.time.Instant;
import java.util.UUID;

/** A photo of a line, known by its ID in attachment-service only (ADR-0011). */
@Embeddable
public record LineAttachment(
        @Column(name = "attachment_id", nullable = false) UUID attachmentId,
        @Column(name = "shipment_id", nullable = false) UUID shipmentId,
        @Column(name = "seller_id", nullable = false) UUID sellerId,
        @Column(name = "created_at", nullable = false) Instant createdAt) {
}
