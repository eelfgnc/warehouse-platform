package com.wfp.inventory.stockitem;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.inventory.support.StaffViewTestBase;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * UC-INVENTORY-003, stock items. Criterion 3 (serialized counts equal the units) is covered through the real
 * reservation and pick in {@code ConsumptionListenerIntegrationTest}.
 */
class StockItemIntegrationTest extends StaffViewTestBase {

    private static final String ITEMS = "/api/v1/stock-items";

    private UUID mug;
    private UUID cup;
    private UUID locationA;
    private UUID itemMug;
    private UUID itemCup;
    private UUID itemEmpty;
    private UUID itemB;

    @BeforeEach
    void stock() {
        mug = product("MUG");
        cup = product("cup");
        locationA = location(warehouseA, "A-01");
        itemMug = stockItem(mug, warehouseA, locationA, 5, 2, "2026-01-01T10:00:00Z");
        itemCup = stockItem(cup, warehouseA, locationA, 1, 0, "2026-02-01T10:00:00Z");
        itemEmpty = stockItem(mug, warehouseA, location(warehouseA, "A-02"), 0, 0, "2026-03-01T10:00:00Z");
        itemB = stockItem(mug, warehouseB, location(warehouseB, "B-01"), 7, 0, "2026-04-01T10:00:00Z");
    }

    /** Criterion 1, BR-1: a worker sees warehouse A only, newest first, with location. */
    @Test
    void aWorkerSeesTheStockOfTheOwnWarehouses() throws Exception {
        JsonNode page = body(staff("WAREHOUSE_WORKER", warehouseA), ITEMS);

        assertThat(values(page, "stockItemId")).containsExactly(itemCup.toString(), itemMug.toString());
        assertThat(page.path("page").path("totalElements").asInt()).isEqualTo(2);
        JsonNode item = page.path("content").get(1);
        assertThat(item.propertyNames()).containsExactlyInAnyOrder("stockItemId", "productId", "sku", "sellerId",
                "trackingMode", "warehouseId", "locationId", "locationCode", "onHand", "reserved", "available");
        assertThat(item.path("sku").asString()).isEqualTo("MUG");
        assertThat(item.path("sellerId").asString()).isEqualTo(seller.toString());
        assertThat(item.path("trackingMode").asString()).isEqualTo("QUANTITY");
        assertThat(item.path("warehouseId").asString()).isEqualTo(warehouseA.toString());
        assertThat(item.path("locationCode").asString()).isEqualTo("A-01");
        assertThat(item.path("onHand").asInt()).isEqualTo(5);
        assertThat(item.path("reserved").asInt()).isEqualTo(2);
        assertThat(item.path("available").asInt()).isEqualTo(3);
        assertThat(values(body(staff("WAREHOUSE_MANAGER", warehouseA, warehouseB), ITEMS), "stockItemId"))
                .containsExactly(itemB.toString(), itemCup.toString(), itemMug.toString());
    }

    /** Criterion 1, A1: a filter outside the scope is an empty page; an empty claim is no access. */
    @Test
    void filtersOutsideTheScopeGiveAnEmptyPage() throws Exception {
        String worker = staff("WAREHOUSE_WORKER", warehouseA);
        JsonNode page = body(worker, ITEMS + "?warehouseId={id}", warehouseB);

        assertThat(values(page, "stockItemId")).isEmpty();
        assertThat(page.path("page").path("totalElements").asInt()).isZero();
        assertThat(values(body(worker, ITEMS + "?productId={id}", mug), "stockItemId"))
                .containsExactly(itemMug.toString());
        assertThat(values(body(staff("WAREHOUSE_WORKER"), ITEMS), "stockItemId")).isEmpty();
    }

    /** A2, main flow 1: an admin sees every warehouse and the filters combine. */
    @Test
    void anAdminFiltersByWarehouseLocationProductAndSeller() throws Exception {
        String admin = admin();
        assertThat(values(body(admin, ITEMS + "?sellerId={id}", seller), "stockItemId"))
                .containsExactly(itemB.toString(), itemCup.toString(), itemMug.toString());
        assertThat(values(body(admin, ITEMS + "?warehouseId={id}", warehouseB), "stockItemId"))
                .containsExactly(itemB.toString());
        assertThat(values(body(admin, ITEMS + "?locationId={id}", locationA), "stockItemId"))
                .containsExactly(itemCup.toString(), itemMug.toString());
        assertThat(values(body(admin, ITEMS + "?locationId={l}&productId={p}", locationA, mug), "stockItemId"))
                .containsExactly(itemMug.toString());
        assertThat(values(body(admin, ITEMS + "?sellerId={id}", UUID.randomUUID()), "stockItemId")).isEmpty();
    }

    /** Criterion 2 and OD-1: empty items only with includeEmpty=true. */
    @Test
    void emptyItemsAreHiddenUnlessAskedFor() throws Exception {
        String worker = staff("WAREHOUSE_WORKER", warehouseA);

        assertThat(values(body(worker, ITEMS + "?includeEmpty=false"), "stockItemId"))
                .doesNotContain(itemEmpty.toString()).hasSize(2);
        assertThat(values(body(worker, ITEMS + "?includeEmpty=true"), "stockItemId"))
                .containsExactly(itemEmpty.toString(), itemCup.toString(), itemMug.toString());
    }

    /** BR-5: createdAt, lastMovementAt and sku, with stable paging. */
    @Test
    void theListIsSortedAndPaged() throws Exception {
        jdbc.sql("UPDATE stock_item SET last_movement_at = '2026-05-01T00:00:00Z' WHERE id = ?")
                .param(itemMug).update();
        String worker = staff("WAREHOUSE_WORKER", warehouseA);

        assertThat(values(body(worker, ITEMS + "?sort=createdAt,asc"), "stockItemId"))
                .containsExactly(itemMug.toString(), itemCup.toString());
        assertThat(values(body(worker, ITEMS + "?sort=lastMovementAt,desc"), "stockItemId"))
                .containsExactly(itemMug.toString(), itemCup.toString());
        assertThat(values(body(worker, ITEMS + "?sort=sku,asc"), "sku")).containsExactly("cup", "MUG");
        JsonNode second = body(worker, ITEMS + "?size=1&page=1");
        assertThat(values(second, "stockItemId")).containsExactly(itemMug.toString());
        assertThat(second.path("page").path("totalElements").asInt()).isEqualTo(2);
        assertThat(body(worker, ITEMS + "?sort=lastMovementAt,desc").path("content").get(0)
                .path("lastMovementAt").asString()).startsWith("2026-05-01T00:00:00");
    }

    /** Stock is listed while the read models still miss the product and the location (or the warehouse). */
    @Test
    void stockOfUnknownProductsAndLocationsIsListed() throws Exception {
        UUID warehouse = UUID.randomUUID();
        UUID product = UUID.randomUUID();
        UUID item = stockItem(product, warehouse, UUID.randomUUID(), 3, 0, "2026-01-01T10:00:00Z");

        JsonNode page = body(staff("WAREHOUSE_WORKER", warehouse), ITEMS + "?sort=sku");

        assertThat(values(page, "stockItemId")).containsExactly(item.toString());
        assertThat(page.path("content").get(0).path("sku").isMissingNode()).isTrue();
        assertThat(page.path("content").get(0).path("locationCode").isMissingNode()).isTrue();
    }

    /** E1, E2, E4: the status and code of every error flow. */
    @Test
    void errorFlows() throws Exception {
        mvc.perform(get(ITEMS)).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        call("Bearer not-a-token", ITEMS).andExpect(status().isUnauthorized());
        for (String role : List.of("SELLER", "SERVICE")) {
            call(token(List.of(role), seller), ITEMS).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        }
        for (String query : List.of("warehouseId=x", "locationId=x", "productId=x", "sellerId=x", "includeEmpty=yes",
                "page=-1", "size=0", "size=101", "sort=onHand", "sort=sku,up")) {
            call(admin(), ITEMS + "?" + query).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
    }
}
