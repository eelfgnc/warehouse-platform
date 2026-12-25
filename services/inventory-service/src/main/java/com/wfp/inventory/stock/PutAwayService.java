package com.wfp.inventory.stock;

import com.wfp.inventory.common.inbox.NonRetryableEventException;
import com.wfp.inventory.readmodel.TrackingMode;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Turns a put away into sellable stock (UC-INVENTORY-013). No audit event (BR-3: inbound audits the put away) and no
 * low-stock evaluation yet (issue #136).
 *
 * <p>A location or product that is not in the read model yet throws {@link IllegalStateException}: retried, then
 * dead-lettered. A payload that contradicts what inventory knows throws {@link NonRetryableEventException}.
 */
@Service
@RequiredArgsConstructor
public class PutAwayService {

    private final StockRepository stock;

    /** Runs in the transaction of the consumer, so a failure also rolls back the inbox row. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void apply(PutAwayRecorded event) {
        event.items().forEach(item -> check(event, item));
        // BR-4: the product rows first, in ascending order, before any stock item or unit
        stock.lockProducts(event.items().stream().map(PutAwayRecorded.Item::productId).toList(), event.sellerId());
        for (var item : event.items()) {
            add(event, item);
        }
    }

    private void check(PutAwayRecorded event, PutAwayRecorded.Item item) {
        UUID warehouseId = stock.warehouseOfLocation(item.locationId()).orElseThrow(() ->
                new IllegalStateException("Location " + item.locationId() + " is not in the read model"));
        if (!warehouseId.equals(event.warehouseId())) {
            throw new NonRetryableEventException(
                    "Location " + item.locationId() + " is not in warehouse " + event.warehouseId());
        }
        UUID sellerId = stock.sellerOfProduct(item.productId()).orElseThrow(() ->
                new IllegalStateException("Product " + item.productId() + " is not in the read model"));
        if (!sellerId.equals(event.sellerId())) {
            throw new NonRetryableEventException(
                    "Product " + item.productId() + " does not belong to seller " + event.sellerId());
        }
    }

    private void add(PutAwayRecorded event, PutAwayRecorded.Item item) {
        UUID stockItemId = stock.addToStockItem(event, item).orElseThrow(() -> new NonRetryableEventException(
                "Stock of product " + item.productId() + " at " + item.locationId() + " has another tracking mode"));
        stock.addToProductStock(item.productId(), item.quantity());
        if (item.trackingMode() == TrackingMode.SERIALIZED) {
            for (var unit : item.units()) {
                // E2: inventory never takes over a unit ID or barcode a second time
                if (!stock.insertUnit(event, item, unit)) {
                    throw new NonRetryableEventException("Unit " + unit.unitId() + " or its barcode already exists");
                }
            }
        }
        stock.insertPutAwayMovement(event, item, stockItemId);
    }
}
