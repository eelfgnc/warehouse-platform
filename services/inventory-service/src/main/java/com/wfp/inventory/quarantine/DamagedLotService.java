package com.wfp.inventory.quarantine;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The lot of a {@code DAMAGED} adjustment (UC-INVENTORY-009), at a quarantine location the caller has checked. It adds
 * the quantity to {@code product_stock.quarantined} and announces the lot; taking the goods out of the stock item and
 * changing the units is the adjustment's part.
 *
 * <p>The caller holds the product lock and inserts the adjustment in the same transaction: the lot's foreign key to it
 * is deferred.
 */
@Service
@RequiredArgsConstructor
public class DamagedLotService {

    private final QuarantineLotRepository lots;
    private final QuarantineEvents events;

    /** @return the number of the new lot */
    @Transactional(propagation = Propagation.MANDATORY)
    public String open(DamagedGoods goods) {
        var location = lots.location(goods.quarantineLocationId()).orElseThrow();
        var lot = new NewLot(goods.lotId(), lots.nextLotNumber(), goods.sellerId(), goods.productId(), goods.sku(),
                goods.trackingMode(), goods.warehouseId(), location, goods.quantity(),
                NewLot.Source.adjustment(goods.adjustmentId()),
                List.of(new InspectionCompleted.Rejection(goods.reason(), goods.quantity(), goods.sellerNote())),
                goods.attachmentIds(),
                goods.units().stream().map(u -> new InspectionCompleted.Unit(u.unitId(), u.barcode(),
                        u.manufacturerSerial(), goods.reason())).toList(),
                goods.createdAt(), goods.createdBy());
        lots.insert(lot);
        lots.insertReasons(lot);
        lots.insertAttachments(lot);
        lots.addToQuarantined(lot);
        lots.insertMovement(lot, goods.createdAt());
        events.created(lot);
        return lot.lotNumber();
    }
}
