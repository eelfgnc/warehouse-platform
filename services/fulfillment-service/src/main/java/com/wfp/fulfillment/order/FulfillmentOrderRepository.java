package com.wfp.fulfillment.order;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.NativeQuery;

interface FulfillmentOrderRepository extends JpaRepository<FulfillmentOrder, UUID> {

    Optional<FulfillmentOrder> findByIdAndSellerId(UUID id, UUID sellerId);

    @NativeQuery("SELECT attachment_id FROM parcel_attachment WHERE order_id = ?1 ORDER BY position")
    List<UUID> packingAttachmentIds(UUID orderId);
}
