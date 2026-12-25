package com.wfp.fulfillment.order;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;

interface FulfillmentOrderRepository extends JpaRepository<FulfillmentOrder, UUID> {

    Optional<FulfillmentOrder> findByIdAndSellerId(UUID id, UUID sellerId);

    boolean existsByQuarantineLotId(UUID quarantineLotId);

    @NativeQuery("SELECT attachment_id FROM parcel_attachment WHERE order_id = ?1 ORDER BY position")
    List<UUID> packingAttachmentIds(UUID orderId);

    /** Written once, at packing (UC-FULFILLMENT-011). */
    @Modifying
    @NativeQuery("INSERT INTO parcel_attachment (order_id, attachment_id, seller_id, position, created_at) "
            + "VALUES (?1, ?2, ?3, ?4, ?5)")
    void addPackingAttachment(UUID orderId, UUID attachmentId, UUID sellerId, int position, Instant createdAt);
}
