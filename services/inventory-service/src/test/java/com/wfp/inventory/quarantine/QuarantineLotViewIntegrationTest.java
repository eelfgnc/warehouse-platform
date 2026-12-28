package com.wfp.inventory.quarantine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.inventory.support.SellerViewTestBase;
import com.wfp.inventory.support.TestTokens;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/** UC-INVENTORY-005. Lots are written as rows: later use cases create the states that no event reaches yet. */
class QuarantineLotViewIntegrationTest extends SellerViewTestBase {

    @Autowired TransactionTemplate transaction;

    private static final String LOTS = "/api/v1/quarantine-lots";
    private static final String OPS = "/api/v1/ops/quarantine-lots";
    private static final String[] STAFF_FIELDS = {"warehouseId", "locationId", "locationCode", "sellerId",
            "sourceShipmentId", "sourceAdjustmentId", "decidedByUserId", "disposedByUserId", "disposalNote",
            "returnOrderId", "returnPickedAt"};

    private final UUID warehouse = UUID.randomUUID();
    private final UUID otherWarehouse = UUID.randomUUID();
    private final UUID location = UUID.randomUUID();
    private UUID product;
    private UUID inspected;
    private UUID damaged;

    @BeforeEach
    void lots() {
        product = product("MUG");
        jdbc.sql("""
                        INSERT INTO location_summary (location_id, warehouse_id, code, type, active, source_version)
                        VALUES (?, ?, 'Q-01', 'QUARANTINE', true, 1)""")
                .params(location, warehouse).update();
        inspected = lot(seller, product, warehouse, "INSPECTION", "2026-01-01T10:00:00Z");
        damaged = lot(seller, product, otherWarehouse, "ADJUSTMENT", "2026-02-01T10:00:00Z");
        reason(damaged, "OTHER", "Dropped while moving");
    }

    /** Criteria 1 and 2 and BR-6: own lots only, newest first, without any warehouse or staff field. */
    @Test
    void aSellerListsOwnLotsWithoutWarehouseData() throws Exception {
        lot(UUID.randomUUID(), product, warehouse, "INSPECTION", "2026-03-01T10:00:00Z");

        JsonNode page = body(sellerToken(), LOTS);

        assertThat(values(page, "lotId")).containsExactly(damaged.toString(), inspected.toString());
        assertThat(page.path("page").path("totalElements").asInt()).isEqualTo(2);
        JsonNode adjustment = page.path("content").get(0);
        assertThat(adjustment.path("sourceType").asString()).isEqualTo("ADJUSTMENT");
        assertThat(adjustment.path("sourceShipmentNumber").isMissingNode()).isTrue();
        JsonNode inspection = page.path("content").get(1);
        assertThat(inspection.path("sourceShipmentNumber").asString()).isEqualTo("IN-00000007");
        assertThat(inspection.propertyNames()).containsExactlyInAnyOrder("lotId", "lotNumber", "productId", "sku",
                "trackingMode", "quantity", "status", "sourceType", "sourceShipmentNumber", "createdAt", "version");
        assertThat(values(body(sellerToken(), LOTS + "?sort=createdAt,asc"), "lotId"))
                .containsExactly(inspected.toString(), damaged.toString());
        assertThat(values(body(sellerToken(), LOTS + "?size=1&page=1"), "lotId"))
                .containsExactly(inspected.toString());
    }

    @Test
    void theSellerListIsFilteredByStatusAndProduct() throws Exception {
        UUID other = product("CUP");
        UUID disposing = lot(seller, other, warehouse, "INSPECTION", "2026-03-01T10:00:00Z");
        decide(disposing, "DISPOSAL_REQUESTED", "DISPOSE");

        assertThat(values(body(sellerToken(), LOTS + "?status=DISPOSAL_REQUESTED"), "lotId"))
                .containsExactly(disposing.toString());
        assertThat(values(body(sellerToken(), LOTS + "?status=DISPOSAL_REQUESTED&status=AWAITING_DECISION"), "lotId"))
                .hasSize(3);
        assertThat(values(body(sellerToken(), LOTS + "?status=&productId={id}", other), "lotId"))
                .containsExactly(disposing.toString());
    }

    /** Criteria 4 and BR-3, BR-5: reason note, photos and units, and nothing about warehouses or staff. */
    @Test
    void theSellerDetailShowsReasonsPhotosAndUnits() throws Exception {
        UUID photo = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO quarantine_lot_attachment (lot_id, attachment_id, seller_id, position)
                        VALUES (?, ?, ?, 0)""")
                .params(damaged, photo, seller).update();
        String barcode = barcode();
        UUID unit = unit(seller, product, barcode, "AVAILABLE", "2026-01-01T00:00:00Z");
        jdbc.sql("""
                        UPDATE inventory_unit SET status = 'QUARANTINED', quarantine_lot_id = ?,
                            quarantine_reason_code = 'OTHER' WHERE id = ?""")
                .params(damaged, unit).update();

        JsonNode lot = body(sellerToken(), LOTS + "/{id}", damaged);

        assertThat(lot.path("reasons").get(0).path("note").asString()).isEqualTo("Dropped while moving");
        assertThat(lot.path("attachmentIds").get(0).asString()).isEqualTo(photo.toString());
        assertThat(lot.path("units").get(0).path("barcode").asString()).isEqualTo(barcode);
        assertThat(lot.path("units").get(0).path("status").asString()).isEqualTo("QUARANTINED");
        assertThat(lot.path("returnRecipient").isMissingNode()).isTrue();
        assertThat(lot.propertyNames()).doesNotContain(STAFF_FIELDS);
        assertThat(lot.toString()).doesNotContain(otherWarehouse.toString());
    }

    /** Criterion 5 and BR-4: the recipient appears after RETURN_TO_SELLER, for the owner and in-scope staff. */
    @Test
    void theReturnRecipientIsShownToTheOwnerAndInScopeStaffOnly() throws Exception {
        decide(inspected, "RETURN_REQUESTED", "RETURN_TO_SELLER");

        JsonNode own = body(sellerToken(), LOTS + "/{id}", inspected);
        assertThat(own.path("decision").asString()).isEqualTo("RETURN_TO_SELLER");
        assertThat(own.path("returnRecipient").path("name").asString()).isEqualTo("Ada Seller");
        assertThat(own.path("returnRecipient").path("address").path("country").asString()).isEqualTo("DE");
        JsonNode staff = body(staff("WAREHOUSE_MANAGER", warehouse), OPS + "/{id}", inspected);
        assertThat(staff.path("returnRecipient").path("email").asString()).isEqualTo("ada@example.com");
        call(staff("WAREHOUSE_MANAGER", otherWarehouse), OPS + "/{id}", inspected).andExpect(status().isNotFound());
        call(token(List.of("SELLER"), UUID.randomUUID()), LOTS + "/{id}", inspected)
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    /** Criterion 3, A2: a manager sees the lots of its warehouses only, with location codes. */
    @Test
    void staffSeeTheLotsOfTheirWarehousesWithLocation() throws Exception {
        String manager = staff("WAREHOUSE_MANAGER", warehouse);

        JsonNode page = body(manager, OPS + "?status=AWAITING_DECISION&sellerId={s}", seller);

        assertThat(values(page, "lotId")).containsExactly(inspected.toString());
        JsonNode row = page.path("content").get(0);
        assertThat(row.path("locationCode").asString()).isEqualTo("Q-01");
        assertThat(row.path("warehouseId").asString()).isEqualTo(warehouse.toString());
        assertThat(row.path("sellerId").asString()).isEqualTo(seller.toString());
        assertThat(values(body(manager, OPS + "?warehouseId={w}", otherWarehouse), "lotId")).isEmpty();
        assertThat(values(body(staff("WAREHOUSE_WORKER", warehouse, otherWarehouse), OPS + "?sellerId={s}", seller),
                "lotId")).containsExactly(damaged.toString(), inspected.toString());
        assertThat(values(body(token(List.of("ADMIN"), null), OPS + "?sellerId={s}&warehouseId={w}", seller,
                otherWarehouse), "lotId")).containsExactly(damaged.toString());
        // no warehouse claim: nothing
        assertThat(values(body(staff("WAREHOUSE_MANAGER"), OPS), "lotId")).isEmpty();
        call(staff("WAREHOUSE_MANAGER"), OPS + "/{id}", inspected).andExpect(status().isNotFound());

        JsonNode detail = body(manager, OPS + "/{id}", inspected);
        assertThat(detail.path("locationId").asString()).isEqualTo(location.toString());
        assertThat(detail.path("sourceShipmentId").asString()).isNotBlank();
        call(manager, OPS + "/{id}", damaged).andExpect(status().isNotFound());
        call(manager, OPS + "/{id}", UUID.randomUUID()).andExpect(status().isNotFound());
    }

    @Test
    void anAdminReadsEverySellersLotsInTheSellerView() throws Exception {
        String admin = token(List.of("ADMIN"), null);

        assertThat(values(body(admin, LOTS + "?sellerId={s}", seller), "lotId")).hasSize(2);
        assertThat(body(admin, LOTS + "/{id}", inspected).path("lotId").asString()).isEqualTo(inspected.toString());
    }

    /** Criterion 6, E4. */
    @Test
    void invalidParametersAreRejected() throws Exception {
        for (String uri : List.of(LOTS + "?status=NONE", LOTS + "?productId=x", LOTS + "?sort=quantity,asc",
                LOTS + "?sort=createdAt,up", LOTS + "?size=101", LOTS + "/x")) {
            call(sellerToken(), uri).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        for (String uri : List.of(OPS + "?warehouseId=x", OPS + "?sellerId=x", OPS + "?sort=sellerId")) {
            call(token(List.of("ADMIN"), null), uri).andExpect(status().isBadRequest());
        }
    }

    /** Criterion 7, E1 and E2. */
    @Test
    void wrongRolesAndMissingTokensAreRejected() throws Exception {
        for (String uri : List.of(LOTS, LOTS + "/" + inspected, OPS, OPS + "/" + inspected)) {
            mvc.perform(get(uri)).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        }
        for (String uri : List.of(LOTS, LOTS + "/" + inspected)) {
            for (String role : List.of("WAREHOUSE_WORKER", "WAREHOUSE_MANAGER")) {
                call(staff(role, warehouse), uri).andExpect(status().isForbidden())
                        .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
            }
        }
        for (String uri : List.of(OPS, OPS + "/" + inspected)) {
            call(sellerToken(), uri).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        }
    }

    private static String staff(String role, UUID... warehouses) {
        return "Bearer " + TestTokens.token(UUID.randomUUID().toString(), List.of(role), null,
                java.util.Arrays.stream(warehouses).map(UUID::toString).toList());
    }

    private UUID lot(UUID sellerId, UUID productId, UUID warehouseId, String source, String createdAt) {
        UUID id = UUID.randomUUID();
        boolean inspection = source.equals("INSPECTION");
        UUID adjustment = inspection ? null : UUID.randomUUID();
        // the lot and its adjustment refer to each other, so they are committed together
        transaction.executeWithoutResult(tx -> {
            jdbc.sql("""
                        INSERT INTO quarantine_lot (id, lot_number, seller_id, product_id, sku, tracking_mode,
                            warehouse_id, location_id, quantity, source_type, source_shipment_id,
                            source_shipment_number, source_shipment_line_id, source_adjustment_id, created_at)
                        VALUES (?, 'QL-' || lpad(nextval('quarantine_lot_number_seq')::text, 8, '0'), ?, ?, 'MUG',
                            'QUANTITY', ?, ?, 2, ?, ?, ?, ?, ?, ?::timestamptz)""")
                .params(id, sellerId, productId, warehouseId, location, source,
                        inspection ? UUID.randomUUID() : null, inspection ? "IN-00000007" : null,
                        inspection ? UUID.randomUUID() : null, adjustment, createdAt)
                .update();
            if (!inspection) {
                damagedAdjustment(adjustment, sellerId, productId, warehouseId, id, createdAt);
            }
        });
        return id;
    }

    private void reason(UUID lotId, String code, String note) {
        jdbc.sql("""
                        INSERT INTO quarantine_lot_reason (id, lot_id, seller_id, reason_code, quantity, note)
                        VALUES (?, ?, ?, ?, 2, ?)""")
                .params(UUID.randomUUID(), lotId, seller, code, note).update();
    }

    private void decide(UUID lotId, String status, String decision) {
        jdbc.sql("""
                        UPDATE quarantine_lot SET status = ?, decision = ?, decided_at = now(), decided_by = ?
                            %s
                        WHERE id = ?""".formatted(decision.equals("DISPOSE") ? "" : """
                        , return_recipient_name = 'Ada Seller', return_recipient_phone = '+4930123456',
                        return_recipient_email = 'ada@example.com', return_address_line1 = 'Main St 1',
                        return_address_city = 'Berlin', return_address_postal_code = '10115',
                        return_address_country = 'DE'"""))
                .params(status, decision, UUID.randomUUID(), lotId).update();
    }
}
