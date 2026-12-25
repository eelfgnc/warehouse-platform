package com.wfp.inventory.quarantine;

import com.wfp.inventory.common.inbox.NonRetryableEventException;
import com.wfp.inventory.common.util.Ids;
import com.wfp.inventory.stock.StockRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Puts the rejected goods of an inspection into quarantine, one lot per rejected line (UC-INVENTORY-012). They never
 * touch {@code stock_item}, so they cannot be reserved (BR-2).
 *
 * <p>The product's details need not be in the read model: the event carries SKU and tracking mode. A location that is not
 * there yet throws {@link IllegalStateException} (retried, then dead-lettered); a payload that contradicts what
 * inventory knows throws {@link NonRetryableEventException}. Either way no lot of the shipment remains.
 */
@Service
@RequiredArgsConstructor
public class InspectionRejectionService {

    private final QuarantineLotRepository lots;
    private final StockRepository stock;
    private final QuarantineEvents events;
    private final Clock clock;

    /** Runs in the transaction of the consumer, so a failure also rolls back the inbox row. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void apply(InspectionCompleted inspection) {
        List<InspectionCompleted.Line> rejected = inspection.lines().stream()
                .filter(line -> line.rejectedQuantity() > 0).toList();
        if (rejected.isEmpty()) {
            return; // A1: accepted goods enter stock at put away
        }
        var location = location(inspection);
        var productIds = rejected.stream().map(InspectionCompleted.Line::productId).toList();
        // all products first, in ascending order (data model 3.3)
        stock.lockProducts(productIds, inspection.sellerId());
        if (lots.belongsToAnotherSeller(productIds, inspection.sellerId())) {
            throw new NonRetryableEventException("A rejected product of shipment " + inspection.shipmentId()
                    + " does not belong to seller " + inspection.sellerId());
        }
        for (var line : rejected) {
            // A2: replayed after its inbox row was purged; checked under the product lock
            if (!lots.existsForLine(line.lineId())) {
                create(inspection, line, location);
            }
        }
    }

    private QuarantineLotRepository.Location location(InspectionCompleted inspection) {
        var id = inspection.quarantineLocationId();
        if (id == null) {
            throw new IllegalStateException("Shipment " + inspection.shipmentId() + " has no quarantine location");
        }
        var location = lots.location(id).orElseThrow(() ->
                new IllegalStateException("Location " + id + " is not in the read model"));
        if (!location.warehouseId().equals(inspection.warehouseId())) {
            throw new NonRetryableEventException(
                    "Location " + id + " is not in warehouse " + inspection.warehouseId());
        }
        return location;
    }

    private void create(InspectionCompleted inspection, InspectionCompleted.Line line,
                        QuarantineLotRepository.Location location) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        var lot = new NewLot(Ids.newId(), lots.nextLotNumber(), inspection.sellerId(), line.productId(), line.sku(),
                line.trackingMode(), inspection.warehouseId(), location, line.rejectedQuantity(),
                NewLot.Source.inspection(inspection.shipmentId(), inspection.shipmentNumber(), line.lineId()),
                line.rejections(), line.attachmentIds(), line.rejectedUnits(), now, null);
        lots.insert(lot);
        lots.insertReasons(lot);
        lots.insertAttachments(lot);
        for (var unit : lot.units()) {
            // BR-4: inventory never takes over a unit ID or barcode a second time
            if (!lots.insertUnit(lot, unit, inspection.inspectedAt())) {
                throw new NonRetryableEventException("Unit " + unit.unitId() + " or its barcode already exists");
            }
        }
        lots.addToQuarantined(lot);
        lots.insertMovement(lot, inspection.inspectedAt());
        events.created(lot);
    }
}
