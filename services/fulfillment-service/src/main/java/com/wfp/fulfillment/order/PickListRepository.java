package com.wfp.fulfillment.order;

import com.wfp.fulfillment.common.util.Ids;
import com.wfp.fulfillment.order.ReservationResult.Allocation;
import com.wfp.fulfillment.order.ReservationResult.Unit;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The pick list of an order, written once when the order becomes READY_FOR_PICKING (UC-FULFILLMENT-005 BR-2). */
@Repository
@RequiredArgsConstructor
class PickListRepository {

    private final JdbcClient jdbc;

    void add(FulfillmentOrder order, UUID lineId, Allocation allocation) {
        UUID id = Ids.newId();
        jdbc.sql("""
                        INSERT INTO pick_allocation (id, order_id, line_id, seller_id, product_id, sku, location_id,
                                                     location_code, quantity)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """)
                .params(id, order.getId(), lineId, order.getSellerId(), allocation.productId(), allocation.sku(),
                        allocation.locationId(), allocation.locationCode(), allocation.quantity())
                .update();
        for (Unit unit : allocation.units()) {
            jdbc.sql("""
                            INSERT INTO pick_allocation_unit (allocation_id, unit_id, order_id, seller_id, barcode,
                                                              manufacturer_serial)
                            VALUES (?, ?, ?, ?, ?, ?)
                            """)
                    .params(id, unit.unitId(), order.getId(), order.getSellerId(), unit.barcode(),
                            unit.manufacturerSerial())
                    .update();
        }
    }
}
