package com.wfp.inventory.occupancy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.inventory.support.StaffViewTestBase;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;

/** UC-INVENTORY-020 over HTTP against PostgreSQL. */
class LocationOccupancyIntegrationTest extends StaffViewTestBase {

    private static final String URL = "/internal/v1/locations/{locationId}/occupancy";
    private static final String AT = "2026-12-01T10:00:00Z";

    @Autowired DataSource dataSource;

    /** Criterion 1, and reserved stock counts too (main flow 3). */
    @ParameterizedTest
    @CsvSource({"3,0", "3,3"})
    void aStockItemWithStockOccupiesTheLocation(int onHand, int reserved) throws Exception {
        UUID location = location(warehouseA, "A-1");
        stockItem(product("MUG-1"), warehouseA, location, onHand, reserved, AT);

        expect(manager(), location, true, 1, 0, 0);
    }

    /** Criterion 2 and A3. */
    @Test
    void onlyEmptyStockItemsLeaveTheLocationFree() throws Exception {
        UUID location = location(warehouseA, "A-1");
        stockItem(product("MUG-1"), warehouseA, location, 0, 0, AT);
        stockItem(product("MUG-2"), warehouseA, location, 0, 0, AT);
        // stock elsewhere does not count
        stockItem(product("MUG-3"), warehouseA, location(warehouseA, "A-2"), 5, 0, AT);

        expect(manager(), location, false, 0, 0, 0);
    }

    /** Criterion 3, first half: a lot alone occupies the location (A2). */
    @ParameterizedTest
    @CsvSource({"AWAITING_DECISION,false,1", "DISPOSAL_REQUESTED,false,1", "RETURN_REQUESTED,false,1",
            "RETURN_REQUESTED,true,0", "DISPOSED,false,0", "RETURNED,true,0"})
    void aLotCountsWhileItsGoodsAreThere(String status, boolean picked, int expected) throws Exception {
        UUID location = location(warehouseA, "Q-1");
        lot(location, status, picked);

        expect(manager(), location, expected > 0, 0, 0, expected);
    }

    /** Criterion 3, second half: the same lot before and after the disposal. */
    @Test
    void aDisposedLotNoLongerCounts() throws Exception {
        UUID location = location(warehouseA, "Q-1");
        UUID lot = lot(location, "AWAITING_DECISION", false);
        expect(manager(), location, true, 0, 0, 1);

        jdbc.sql("""
                UPDATE quarantine_lot SET status = 'DISPOSED', decision = 'DISPOSE', decided_at = now(),
                    decided_by = gen_random_uuid(), disposed_at = now() WHERE id = ?""").param(lot).update();

        expect(manager(), location, false, 0, 0, 0);
    }

    /** Criterion 4, and every unit that is located there counts. */
    @ParameterizedTest
    @ValueSource(strings = {"AVAILABLE", "RESERVED", "QUARANTINED"})
    void aUnitAtTheLocationOccupiesIt(String status) throws Exception {
        UUID location = location(warehouseA, "A-1");
        UUID product = product("CAM-1");
        UUID unit = unitAt(product, warehouseA, location, barcode(), "AVAILABLE", AT);
        if ("RESERVED".equals(status)) {
            jdbc.sql("""
                    WITH r AS (
                        INSERT INTO reservation (id, fulfillment_order_id, seller_id, warehouse_id, recipient_country,
                                                 reserved_at)
                        VALUES (gen_random_uuid(), gen_random_uuid(), ?, ?, 'DE', now())
                        RETURNING id)
                    UPDATE inventory_unit SET status = 'RESERVED', current_reservation_id = (SELECT id FROM r)
                    WHERE id = ?""").params(seller, warehouseA, unit).update();
        } else if ("QUARANTINED".equals(status)) {
            jdbc.sql("UPDATE inventory_unit SET status = 'QUARANTINED', quarantine_lot_id = ? WHERE id = ?")
                    .params(lot(location(warehouseA, "Q-1"), "AWAITING_DECISION", false), unit).update();
        }

        expect(manager(), location, true, 0, 1, 0);
    }

    /** Units that left their location (picked, lost, disposed, ...) have none, so they count nowhere. */
    @Test
    void unitsWithoutALocationDoNotCount() throws Exception {
        UUID location = location(warehouseA, "A-1");
        UUID product = product("CAM-1");
        for (String status : List.of("PICKED", "PACKED", "SHIPPED", "LOST")) {
            unitAt(product, warehouseA, null, barcode(), status, AT);
        }

        expect(manager(), location, false, 0, 0, 0);
    }

    /** Criterion 5 and A1: also for a manager without any warehouse. */
    @Test
    void anUnknownLocationIsNotOccupied() throws Exception {
        UUID unknown = UUID.randomUUID();

        expect(manager(), unknown, false, 0, 0, 0);
        expect(staff("WAREHOUSE_MANAGER"), unknown, false, 0, 0, 0);
        expect(service(), unknown, false, 0, 0, 0);
    }

    /** Criterion 6 and E3. */
    @Test
    void aManagerSeesOnlyLocationsOfTheirWarehouses() throws Exception {
        UUID location = location(warehouseB, "B-1");
        stockItem(product("MUG-1"), warehouseB, location, 2, 0, AT);

        for (String outsider : List.of(manager(), staff("WAREHOUSE_MANAGER"))) {
            occupancy(outsider, location).andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"))
                    .andExpect(jsonPath("$.stockItemCount").doesNotExist());
        }
        expect(staff("WAREHOUSE_MANAGER", warehouseA, warehouseB), location, true, 1, 0, 0);
        expect(admin(), location, true, 1, 0, 0);
        expect(service(), location, true, 1, 0, 0);
    }

    /** Criterion 6, E2 and criterion 9: no other role, not even with the location's warehouse. */
    @ParameterizedTest
    @ValueSource(strings = {"SELLER", "WAREHOUSE_WORKER"})
    void otherRolesAreDenied(String role) throws Exception {
        String token = "SELLER".equals(role) ? sellerToken() : staff(role, warehouseA);

        occupancy(token, location(warehouseA, "A-1")).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        occupancy(token, UUID.randomUUID()).andExpect(status().isForbidden());
    }

    /** E1, E4 and criterion 8. */
    @Test
    void errorsAreProblemDetails() throws Exception {
        mvc.perform(get(URL, UUID.randomUUID())).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        occupancy("Bearer nonsense", UUID.randomUUID()).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        occupancy(admin(), "A-1").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("locationId"));
    }

    /** Criterion 7 and BR-1: it answers while another transaction locks the stock, and writes nothing. */
    @Test
    void theQueryTakesNoLocksAndWritesNothing() throws Exception {
        UUID location = location(warehouseA, "A-1");
        stockItem(product("MUG-1"), warehouseA, location, 2, 0, AT);
        lot(location, "AWAITING_DECISION", false);
        List<Map<String, Object>> before = written();

        try (var connection = dataSource.getConnection(); var lock = connection.createStatement()) {
            connection.setAutoCommit(false);
            lock.execute("SELECT 1 FROM product_stock FOR UPDATE");
            lock.execute("SELECT 1 FROM stock_item FOR UPDATE");
            lock.execute("SELECT 1 FROM quarantine_lot FOR UPDATE");
            lock.execute("SELECT 1 FROM location_summary FOR UPDATE");
            String token = manager();
            assertTimeoutPreemptively(Duration.ofSeconds(10),
                    () -> expect(token, location, true, 1, 0, 1));
            connection.rollback();
        }

        assertThat(written()).isEqualTo(before);
    }

    private List<Map<String, Object>> written() {
        // the outbox relay of the shared context marks rows of other tests as sent, so only the rows are counted
        return jdbc.sql("""
                SELECT (SELECT count(*) FROM outbox_event) AS events,
                       (SELECT count(*) FROM stock_movement) AS movements,
                       (SELECT count(*) FROM idempotency_record) AS records,
                       (SELECT sum(version) FROM stock_item) AS item_versions""").query().listOfRows();
    }

    private String manager() {
        return staff("WAREHOUSE_MANAGER", warehouseA);
    }

    private static String service() {
        return token(List.of("SERVICE"), null);
    }

    private ResultActions occupancy(String authorization, Object locationId) throws Exception {
        return call(authorization, URL, locationId);
    }

    private void expect(String authorization, UUID locationId, boolean occupied, int stockItems, int units, int lots)
            throws Exception {
        occupancy(authorization, locationId).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(5))
                .andExpect(jsonPath("$.locationId").value(locationId.toString()))
                .andExpect(jsonPath("$.occupied").value(occupied))
                .andExpect(jsonPath("$.stockItemCount").value(stockItems))
                .andExpect(jsonPath("$.inventoryUnitCount").value(units))
                .andExpect(jsonPath("$.quarantineLotCount").value(lots));
    }

    /** A lot from an inspection, in any status the table allows. */
    private UUID lot(UUID locationId, String status, boolean picked) {
        UUID id = UUID.randomUUID();
        String decision = switch (status) {
            case "AWAITING_DECISION" -> null;
            case "DISPOSAL_REQUESTED", "DISPOSED" -> "DISPOSE";
            default -> "RETURN_TO_SELLER";
        };
        jdbc.sql("""
                        INSERT INTO quarantine_lot (id, lot_number, seller_id, product_id, sku, tracking_mode,
                            warehouse_id, location_id, quantity, source_type, source_shipment_id,
                            source_shipment_number, source_shipment_line_id, status, decision, decided_at, decided_by,
                            return_recipient_name, return_recipient_phone, return_recipient_email,
                            return_address_line1, return_address_city, return_address_postal_code,
                            return_address_country, return_picked_at, returned_at, disposed_at)
                        SELECT :id, 'QL-' || lpad(nextval('quarantine_lot_number_seq')::text, 8, '0'), :seller,
                            gen_random_uuid(), 'MUG', 'QUANTITY', :warehouse, :location, 1, 'INSPECTION',
                            gen_random_uuid(), 'IS-1', gen_random_uuid(), :status, d.decision,
                            CASE WHEN d.decision IS NOT NULL THEN now() END,
                            CASE WHEN d.decision IS NOT NULL THEN gen_random_uuid() END,
                            r.name, r.phone, r.email, r.line1, r.city, r.postal_code, r.country,
                            CASE WHEN :picked THEN now() END,
                            CASE WHEN :status = 'RETURNED' THEN now() END,
                            CASE WHEN :status = 'DISPOSED' THEN now() END
                        FROM (SELECT CAST(:decision AS varchar) AS decision) d
                        LEFT JOIN (VALUES ('Jo', '+4930123', 'jo@example.com', 'Street 1', 'Berlin', '10115', 'DE'))
                            AS r (name, phone, email, line1, city, postal_code, country)
                            ON d.decision = 'RETURN_TO_SELLER'""")
                .param("id", id).param("seller", seller).param("warehouse", warehouseA)
                .param("location", locationId).param("status", status).param("picked", picked)
                .param("decision", decision, java.sql.Types.VARCHAR)
                .update();
        return id;
    }
}
