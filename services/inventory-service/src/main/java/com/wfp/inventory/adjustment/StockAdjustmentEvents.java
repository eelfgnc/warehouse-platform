package com.wfp.inventory.adjustment;

import com.wfp.inventory.common.audit.AuditEventPublisher;
import com.wfp.inventory.common.outbox.OutboundEvent;
import com.wfp.inventory.common.outbox.OutboxPublisher;
import com.wfp.inventory.common.util.Timestamps;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * {@code inventory.StockAdjusted.v1} and the audit entry, written in the caller's transaction. The staff-only note
 * goes into neither (PO-1). The audit entry is visible to the seller, so its details name no location and no text.
 */
@Component
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class StockAdjustmentEvents {

    static final String TOPIC = "inventory.stock.events";
    static final String ADJUSTED = "inventory.StockAdjusted.v1";

    private final OutboxPublisher outbox;
    private final AuditEventPublisher audit;

    void adjusted(NewAdjustment a) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("adjustmentId", a.id().toString());
        data.put("sellerId", a.sellerId().toString());
        data.put("productId", a.productId().toString());
        data.put("sku", a.sku());
        data.put("warehouseId", a.warehouseId().toString());
        data.put("locationId", a.locationId().toString());
        data.put("quantityDelta", a.quantityDelta());
        data.put("units", a.units().stream().map(StockAdjustmentEvents::unit).toList());
        data.put("reasonCode", a.reason().name());
        if (a.sellerNote() != null) {
            data.put("sellerNote", a.sellerNote());
        }
        data.put("adjustedByUserId", a.adjustedBy().toString());
        data.put("adjustedAt", Timestamps.format(a.adjustedAt()));
        String key = a.productId().toString();
        outbox.publish(new OutboundEvent(TOPIC, key, ADJUSTED, key, a.sellerId(), data));

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("sku", a.sku());
        details.put("quantityDelta", a.quantityDelta());
        details.put("reasonCode", a.reason().name());
        audit.record("STOCK_ADJUSTED", "STOCK_ADJUSTMENT", a.id(), a.sellerId(), a.warehouseId(), details);
    }

    private static Map<String, Object> unit(NewAdjustment.Unit u) {
        Map<String, Object> unit = new LinkedHashMap<>();
        unit.put("unitId", u.id().toString());
        unit.put("barcode", u.barcode());
        if (u.manufacturerSerial() != null) {
            unit.put("manufacturerSerial", u.manufacturerSerial());
        }
        return unit;
    }
}
