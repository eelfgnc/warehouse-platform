package com.wfp.inventory.unit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.inventory.support.StaffViewTestBase;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** UC-INVENTORY-003, units. States that no event reaches yet (moves, lost, disposed) are written as rows. */
class StaffInventoryUnitIntegrationTest extends StaffViewTestBase {

    private static final String UNITS = "/api/v1/ops/inventory-units";

    private final String barcodeA = barcode();
    private UUID product;
    private UUID locationA;
    private UUID unitA;
    private UUID shipped;
    private UUID unitB;

    @BeforeEach
    void units() {
        product = product("MUG");
        locationA = location(warehouseA, "A-01");
        unitA = unitAt(product, warehouseA, locationA, barcodeA, "AVAILABLE", "2026-01-01T10:00:00Z");
        shipped = unitAt(product, warehouseA, null, barcode(), "SHIPPED", "2026-02-01T10:00:00Z");
        unitB = unitAt(product, warehouseB, location(warehouseB, "B-01"), barcode(), "AVAILABLE",
                "2026-03-01T10:00:00Z");
    }

    /** Criterion 1, BR-1, BR-4: a worker sees warehouse A only, with location while the unit has one. */
    @Test
    void aWorkerSeesTheUnitsOfTheOwnWarehouses() throws Exception {
        String worker = staff("WAREHOUSE_WORKER", warehouseA);
        JsonNode page = body(worker, UNITS);

        assertThat(values(page, "unitId")).containsExactly(shipped.toString(), unitA.toString());
        assertThat(page.path("page").path("totalElements").asInt()).isEqualTo(2);
        JsonNode located = page.path("content").get(1);
        assertThat(located.propertyNames()).containsExactlyInAnyOrder("unitId", "barcode", "productId", "sku",
                "sellerId", "status", "warehouseId", "locationId", "locationCode", "updatedAt");
        assertThat(located.path("locationCode").asString()).isEqualTo("A-01");
        assertThat(located.path("warehouseId").asString()).isEqualTo(warehouseA.toString());
        assertThat(located.path("sellerId").asString()).isEqualTo(seller.toString());
        assertThat(page.path("content").get(0).path("locationId").isMissingNode()).isTrue();

        JsonNode outside = body(worker, UNITS + "?warehouseId={id}", warehouseB);
        assertThat(values(outside, "unitId")).isEmpty();
        assertThat(outside.path("page").path("totalElements").asInt()).isZero();
        assertThat(values(body(staff("WAREHOUSE_MANAGER"), UNITS), "unitId")).isEmpty();
    }

    /** Main flow 2, BR-5, BR-6, A2: filters, the scanned barcode, sort and paging. */
    @Test
    void unitsAreFilteredSortedAndPaged() throws Exception {
        String admin = admin();
        assertThat(values(body(admin, UNITS + "?sellerId={id}", seller), "unitId"))
                .containsExactly(unitB.toString(), shipped.toString(), unitA.toString());
        assertThat(values(body(admin, UNITS + "?productId={id}&status=AVAILABLE", product), "unitId"))
                .containsExactly(unitB.toString(), unitA.toString());
        assertThat(values(body(admin, UNITS + "?productId={id}&status=SHIPPED&status=LOST", product), "unitId"))
                .containsExactly(shipped.toString());
        assertThat(values(body(admin, UNITS + "?locationId={id}", locationA), "unitId"))
                .containsExactly(unitA.toString());
        assertThat(values(body(admin, UNITS + "?warehouseId={id}", warehouseB), "unitId"))
                .containsExactly(unitB.toString());
        // a hand scanner: exact value, surrounding blanks and the line end removed, case-sensitive
        assertThat(values(body(admin, UNITS + "?barcode={b}", " " + barcodeA + "\n"), "unitId"))
                .containsExactly(unitA.toString());
        assertThat(values(body(admin, UNITS + "?barcode={b}", barcodeA.toLowerCase()), "unitId")).isEmpty();
        assertThat(values(body(admin, UNITS + "?barcode={b}", barcodeA.substring(0, 11)), "unitId")).isEmpty();
        assertThat(values(body(staff("WAREHOUSE_WORKER", warehouseB), UNITS + "?barcode={b}", barcodeA), "unitId"))
                .isEmpty();
        assertThat(values(body(admin, UNITS + "?sellerId={id}&sort=createdAt,asc&size=1&page=1", seller), "unitId"))
                .containsExactly(shipped.toString());
        assertThat(values(body(admin, UNITS + "?sellerId={id}&sort=barcode,asc", seller), "barcode")).isSorted();
    }

    /** Units in every status are listed, and one of an unknown product and location too. */
    @Test
    void everyStatusAndUnknownReferencesAreListed() throws Exception {
        UUID warehouse = UUID.randomUUID();
        UUID unknownProduct = UUID.randomUUID();
        UUID reservation = reservation(warehouse);
        UUID lot = lot(warehouse, unknownProduct);
        List<String> expected = new ArrayList<>();
        for (UnitStatus unitStatus : UnitStatus.values()) {
            UUID id = UUID.randomUUID();
            String name = unitStatus.name();
            jdbc.sql("""
                            INSERT INTO inventory_unit (id, barcode, seller_id, product_id, warehouse_id, location_id,
                                                        status, current_reservation_id, quarantine_lot_id,
                                                        source_shipment_id)
                            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                    .params(id, barcode(), seller, unknownProduct, warehouse, UUID.randomUUID(), name, reservation,
                            lot, UUID.randomUUID())
                    .update();
            expected.add(id.toString());
        }
        String worker = staff("WAREHOUSE_WORKER", warehouse);

        JsonNode page = body(worker, UNITS + "?size=100");

        assertThat(values(page, "unitId")).containsExactlyInAnyOrderElementsOf(expected);
        assertThat(values(page, "status")).hasSize(UnitStatus.values().length).doesNotHaveDuplicates();
        assertThat(page.path("content").get(0).path("sku").isMissingNode()).isTrue();
        assertThat(page.path("content").get(0).path("locationCode").isMissingNode()).isTrue();
        assertThat(page.path("content").get(0).path("locationId").asString()).isNotEmpty();
        assertThat(values(body(worker, UNITS + "?status=QUARANTINED"), "unitId")).hasSize(1);
        JsonNode detail = body(worker, UNITS + "/{id}", expected.getFirst());
        assertThat(detail.path("quarantineLotId").asString()).isEqualTo(lot.toString());
        assertThat(detail.path("reservationId").asString()).isEqualTo(reservation.toString());
    }

    /** Main flow 3: the history with moves, locations, causes and the acting user, oldest first. */
    @Test
    void theDetailHasTheFullHistory() throws Exception {
        UUID shipment = UUID.randomUUID();
        UUID move = UUID.randomUUID();
        UUID actor = UUID.randomUUID();
        UUID target = location(warehouseA, "A-09");
        entry(unitA, null, "AVAILABLE", "PUT_AWAY", shipment, locationA, null, "2026-01-01T10:00:00Z");
        entry(unitA, "AVAILABLE", "AVAILABLE", "MOVE", move, target, actor, "2026-01-02T10:00:00Z");

        JsonNode unit = body(staff("WAREHOUSE_MANAGER", warehouseA), UNITS + "/{id}", unitA);

        assertThat(unit.propertyNames()).containsExactlyInAnyOrder("unitId", "barcode", "productId", "sku",
                "sellerId", "status", "warehouseId", "locationId", "locationCode", "updatedAt", "history");
        assertThat(unit.path("locationCode").asString()).isEqualTo("A-01");
        JsonNode first = unit.path("history").get(0);
        assertThat(first.path("fromStatus").isMissingNode()).isTrue();
        assertThat(first.path("cause").asString()).isEqualTo("PUT_AWAY");
        assertThat(first.path("causeId").asString()).isEqualTo(shipment.toString());
        assertThat(first.path("actorUserId").isMissingNode()).isTrue();
        assertThat(first.path("warehouseId").asString()).isEqualTo(warehouseA.toString());
        assertThat(first.path("locationCode").asString()).isEqualTo("A-01");
        JsonNode second = unit.path("history").get(1);
        assertThat(second.path("cause").asString()).isEqualTo("MOVE");
        assertThat(second.path("causeId").asString()).isEqualTo(move.toString());
        assertThat(second.path("actorUserId").asString()).isEqualTo(actor.toString());
        assertThat(second.path("locationId").asString()).isEqualTo(target.toString());
        assertThat(second.path("locationCode").asString()).isEqualTo("A-09");
        // the seller still sees neither the move nor the location
        JsonNode seen = body(sellerToken(), "/api/v1/inventory-units/{id}", unitA);
        assertThat(seen.path("history").valueStream().map(e -> e.path("cause").asString()))
                .containsExactly("PUT_AWAY");
        assertThat(seen.has("locationId")).isFalse();
    }

    /** Criterion 4, E3: another warehouse's unit and an unknown one are the same 404. */
    @Test
    void aUnitOutsideTheScopeIsNotFound() throws Exception {
        String manager = staff("WAREHOUSE_MANAGER", warehouseA);
        for (UUID id : List.of(unitB, UUID.randomUUID())) {
            call(manager, UNITS + "/{id}", id).andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        }
        call(staff("WAREHOUSE_WORKER"), UNITS + "/{id}", unitA).andExpect(status().isNotFound());
        call(admin(), UNITS + "/{id}", unitB).andExpect(status().isOk());
    }

    /** Criterion 5, E1, E2, E4. */
    @Test
    void errorFlows() throws Exception {
        for (String uri : List.of(UNITS, UNITS + "/" + unitA)) {
            mvc.perform(get(uri)).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
            for (String role : List.of("SELLER", "SERVICE")) {
                call(token(List.of(role), seller), uri).andExpect(status().isForbidden())
                        .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
            }
        }
        for (String query : List.of("productId=x", "warehouseId=x", "locationId=x", "sellerId=x", "status=GONE",
                "barcode=IU00000000000000000001", "page=-1", "size=101", "sort=sku")) {
            call(admin(), UNITS + "?" + query).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        call(admin(), UNITS + "?barcode={b}", "IU\u0000").andExpect(status().isBadRequest());
        call(admin(), UNITS + "/x").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    private void entry(UUID unit, String from, String to, String cause, UUID causeId, UUID location, UUID actor,
                       String at) {
        jdbc.sql("""
                        INSERT INTO inventory_unit_history (id, unit_id, seller_id, from_status, to_status,
                                                            warehouse_id, location_id, cause, cause_id, occurred_at,
                                                            created_by)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::timestamptz, ?)""")
                .params(UUID.randomUUID(), unit, seller, from, to, warehouseA, location, cause, causeId, at, actor)
                .update();
    }

    private UUID reservation(UUID warehouse) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO reservation (id, fulfillment_order_id, seller_id, warehouse_id, recipient_country,
                                                 reserved_at)
                        VALUES (?, ?, ?, ?, 'DE', now())""")
                .params(id, UUID.randomUUID(), seller, warehouse).update();
        return id;
    }

    private UUID lot(UUID warehouse, UUID productId) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO quarantine_lot (id, lot_number, seller_id, product_id, sku, tracking_mode,
                                                    warehouse_id, location_id, quantity, source_type,
                                                    source_shipment_id, source_shipment_number,
                                                    source_shipment_line_id)
                        VALUES (?, ?, ?, ?, 'X', 'SERIALIZED', ?, ?, 1, 'INSPECTION', ?, 'IN-00000001', ?)""")
                .params(id, "QL-%08d".formatted(java.util.concurrent.ThreadLocalRandom.current().nextInt(100_000_000)),
                        seller, productId, warehouse, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID())
                .update();
        return id;
    }
}
