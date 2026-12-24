package com.wfp.fulfillment.order;

import com.wfp.fulfillment.common.util.Ids;
import com.wfp.fulfillment.order.ReservationResult.Allocation;
import com.wfp.fulfillment.order.ReservationResult.Unit;
import com.wfp.fulfillment.order.dto.PickAllocation;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The pick list of an order, written once when the order becomes READY_FOR_PICKING (UC-FULFILLMENT-005 BR-2) and kept
 * after a cancellation.
 */
@Repository
@RequiredArgsConstructor
class PickListRepository {

    private final JdbcClient jdbc;

    /** By location, the order in which a picker walks. */
    List<PickAllocation> find(UUID orderId) {
        Map<UUID, List<PickAllocation.Unit>> units = new HashMap<>();
        jdbc.sql("""
                        SELECT allocation_id, unit_id, barcode, manufacturer_serial
                        FROM pick_allocation_unit WHERE order_id = ? ORDER BY barcode
                        """)
                .param(orderId)
                .query(rs -> {
                    units.computeIfAbsent(rs.getObject("allocation_id", UUID.class), id -> new ArrayList<>())
                            .add(new PickAllocation.Unit(rs.getObject("unit_id", UUID.class),
                                    rs.getString("barcode"), rs.getString("manufacturer_serial")));
                });
        return jdbc.sql("""
                        SELECT id, product_id, sku, location_id, location_code, quantity
                        FROM pick_allocation WHERE order_id = ? ORDER BY location_code, sku, id
                        """)
                .param(orderId)
                .query((rs, row) -> {
                    UUID id = rs.getObject("id", UUID.class);
                    return new PickAllocation(id, rs.getObject("product_id", UUID.class), rs.getString("sku"),
                            rs.getObject("location_id", UUID.class), rs.getString("location_code"),
                            rs.getInt("quantity"), units.getOrDefault(id, List.of()));
                })
                .list();
    }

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
