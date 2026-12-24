package com.wfp.inbound.shipment;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

interface InboundShipmentRepository extends JpaRepository<InboundShipment, UUID> {

    Optional<InboundShipment> findByIdAndSellerId(UUID id, UUID sellerId);

    /** For changes: parallel requests wait, so the second one sees the new version. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM InboundShipment s WHERE s.id = :id AND s.sellerId = :sellerId")
    Optional<InboundShipment> findForUpdate(UUID id, UUID sellerId);

    /** Like {@link #findForUpdate} for staff, who have no tenant; the caller checks the warehouse scope. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM InboundShipment s WHERE s.id = :id")
    Optional<InboundShipment> findForStaffUpdate(UUID id);
}
