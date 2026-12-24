package com.wfp.inventory.unit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.inventory.support.SellerViewTestBase;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/** UC-INVENTORY-002. */
class InventoryUnitIntegrationTest extends SellerViewTestBase {

    private static final String LIST = "/api/v1/inventory-units";
    private static final String ONE = "/api/v1/inventory-units/{unitId}";

    /** Criterion 2: exactly the fields of the use case, nothing about warehouses, locations or actors. */
    @Test
    void listAndDetailShowNoLocationOrWarehouse() throws Exception {
        UUID product = product("U-1");
        String barcode = barcode();
        UUID unit = unit(seller, product, barcode, "AVAILABLE", "2026-12-01T00:00:00Z");
        history(unit, null, "AVAILABLE", "PUT_AWAY", "2026-12-01T00:00:00Z");

        JsonNode row = body(sellerToken(), LIST).path("content").get(0);
        JsonNode detail = body(sellerToken(), ONE, unit);

        assertThat(row.propertyNames()).containsExactlyInAnyOrder("unitId", "barcode", "manufacturerSerial",
                "productId", "sku", "status", "updatedAt");
        assertThat(detail.propertyNames()).containsExactlyInAnyOrder("unitId", "barcode", "manufacturerSerial",
                "productId", "sku", "status", "updatedAt", "history");
        assertThat(detail.path("history").get(0).propertyNames())
                .containsExactlyInAnyOrder("toStatus", "cause", "occurredAt");
        assertThat(row.path("barcode").asString()).isEqualTo(barcode);
        assertThat(row.path("sku").asString()).isEqualTo("U-1");
        assertThat(row.path("updatedAt").asString()).isEqualTo("2026-12-01T00:00:00.000Z");
    }

    /**
     * Criteria 3 and 4: every status change in chronological order, and no entry for a staff move (PO-9). The cause is
     * its type only (OD-1).
     */
    @Test
    void theHistoryListsStatusChangesInOrderWithoutStaffMoves() throws Exception {
        UUID unit = unit(seller, product("H-1"), barcode(), "AVAILABLE",
                "2026-12-01T00:00:00Z");
        history(unit, "RESERVED", "AVAILABLE", "RELEASED", "2026-12-04T00:00:00Z");
        history(unit, null, "AVAILABLE", "PUT_AWAY", "2026-12-01T00:00:00Z");
        history(unit, "AVAILABLE", "AVAILABLE", "MOVE", "2026-12-02T00:00:00Z");
        history(unit, "AVAILABLE", "RESERVED", "RESERVED", "2026-12-03T00:00:00Z");

        JsonNode history = body(sellerToken(), ONE, unit).path("history");

        assertThat(history.valueStream().map(e -> e.path("cause").asString()))
                .containsExactly("PUT_AWAY", "RESERVED", "RELEASED");
        assertThat(history.get(1).path("fromStatus").asString()).isEqualTo("AVAILABLE");
        assertThat(history.get(1).path("toStatus").asString()).isEqualTo("RESERVED");
        assertThat(history.get(1).path("occurredAt").asString()).isEqualTo("2026-12-03T00:00:00.000Z");
    }

    /** A unit whose product details have not arrived is shown without SKU, not hidden. */
    @Test
    void aUnitOfAnUnknownProductHasNoSku() throws Exception {
        UUID unit = unit(seller, UUID.randomUUID(), barcode(), "AVAILABLE", "2026-12-01T00:00:00Z");

        assertThat(body(sellerToken(), ONE, unit).has("sku")).isFalse();
        assertThat(body(sellerToken(), LIST).path("content")).hasSize(1);
    }

    /** Main flow 1, BR-5 (TL-14). */
    @Test
    void filtersByProductStatusAndBarcode() throws Exception {
        UUID first = product("P-1");
        UUID second = product("P-2");
        String barcode = barcode();
        UUID a = unit(seller, first, barcode, "AVAILABLE", "2026-12-01T00:00:00Z");
        UUID b = unit(seller, first, barcode(), "LOST", "2026-12-02T00:00:00Z");
        UUID c = unit(seller, second, barcode(), "SHIPPED", "2026-12-03T00:00:00Z");

        assertThat(ids("?productId=" + first)).containsExactly(b, a);
        assertThat(ids("?status=LOST")).containsExactly(b);
        assertThat(ids("?status=LOST&status=SHIPPED")).containsExactly(c, b);
        assertThat(ids("?status=")).containsExactly(c, b, a);
        assertThat(ids("?barcode=" + barcode)).containsExactly(a);
        assertThat(values(body(sellerToken(), LIST + "?barcode={barcode}", " " + barcode + " "), "unitId"))
                .containsExactly(a.toString());
        assertThat(ids("?barcode=" + barcode.toLowerCase())).isEmpty();
        assertThat(ids("?barcode=" + barcode.substring(0, 8))).isEmpty();
        assertThat(ids("?barcode=" + barcode + "&status=LOST")).isEmpty();
    }

    /** BR-4 (TL-13). */
    @Test
    void sortsByTheAllowedFieldsAndPages() throws Exception {
        UUID product = product("S-1");
        UUID older = unit(seller, product, "IU-B-" + seller.toString().substring(28), "AVAILABLE",
                "2026-12-01T00:00:00Z");
        UUID newer = unit(seller, product, "IU-A-" + seller.toString().substring(28), "AVAILABLE",
                "2026-12-02T00:00:00Z");
        jdbc.sql("UPDATE inventory_unit SET updated_at = '2026-12-09T00:00:00Z' WHERE id = ?").param(older).update();

        assertThat(ids("")).containsExactly(newer, older);
        assertThat(ids("?sort=createdAt,asc")).containsExactly(older, newer);
        assertThat(ids("?sort=updatedAt,desc")).containsExactly(older, newer);
        assertThat(ids("?sort=barcode")).containsExactly(newer, older);
        JsonNode second = body(sellerToken(), LIST + "?size=1&page=1");
        assertThat(values(second, "unitId")).containsExactly(older.toString());
        assertThat(second.path("page").path("totalElements").asInt()).isEqualTo(2);
    }

    /** E4 and the validations table. */
    @ParameterizedTest
    @ValueSource(strings = {"?status=BROKEN", "?status=available", "?productId=1", "?sort=status",
            "?sort=barcode,up", "?barcode=123456789012345678901", "?size=101", "?page=-1"})
    void invalidQueryParametersAreRejected(String query) throws Exception {
        call(sellerToken(), LIST + query).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void aBarcodeWithNulIsRejected() throws Exception {
        call(sellerToken(), LIST + "?barcode={barcode}", "IU\u0000").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    /** Criterion 1, A2, E3: another seller's units do not exist for a seller. */
    @Test
    void aSellerNeverSeesAnotherSellersUnits() throws Exception {
        UUID other = UUID.randomUUID();
        String barcode = barcode();
        UUID foreign = unit(other, UUID.randomUUID(), barcode, "AVAILABLE", "2026-12-01T00:00:00Z");

        assertThat(ids("")).isEmpty();
        assertThat(ids("?barcode=" + barcode)).isEmpty();
        assertThat(ids("?sellerId=" + other)).isEmpty();
        assertThat(body(sellerToken(), LIST + "?barcode=" + barcode).path("page").path("totalElements").asInt())
                .isZero();
        call(sellerToken(), ONE, foreign).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        call(sellerToken(), ONE, UUID.randomUUID()).andExpect(status().isNotFound());
        call(sellerToken(), ONE, "1").andExpect(status().isBadRequest());
    }

    /** A1. */
    @Test
    void anAdminReadsAnySellerAndMayFilter() throws Exception {
        String barcode = barcode();
        UUID unit = unit(seller, product("A-1"), barcode, "AVAILABLE", "2026-12-01T00:00:00Z");
        String admin = token(List.of("ADMIN"), null);

        assertThat(values(body(admin, LIST + "?sellerId=" + seller), "unitId")).containsExactly(unit.toString());
        assertThat(values(body(admin, LIST + "?barcode=" + barcode), "unitId")).containsExactly(unit.toString());
        assertThat(body(admin, LIST + "?sellerId=" + UUID.randomUUID()).path("content")).isEmpty();
        assertThat(body(admin, ONE, unit).path("barcode").asString()).isEqualTo(barcode);
    }

    /** Criteria 5 and 6, E1 and E2. */
    @ParameterizedTest
    @ValueSource(strings = {"WAREHOUSE_WORKER", "WAREHOUSE_MANAGER", "SERVICE"})
    void otherRolesAreForbidden(String role) throws Exception {
        for (String uri : List.of(LIST, LIST + "/" + UUID.randomUUID())) {
            call(token(List.of(role), null), uri).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        }
    }

    @Test
    void aRequestWithoutTokenIsUnauthenticated() throws Exception {
        for (String uri : List.of(LIST, LIST + "/" + UUID.randomUUID())) {
            call("", uri).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        }
    }

    private List<UUID> ids(String query) throws Exception {
        return values(body(sellerToken(), LIST + query), "unitId").stream().map(UUID::fromString).toList();
    }
}
