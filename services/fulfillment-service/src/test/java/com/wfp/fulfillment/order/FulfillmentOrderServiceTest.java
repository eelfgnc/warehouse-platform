package com.wfp.fulfillment.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.wfp.fulfillment.common.error.ApiException;
import com.wfp.fulfillment.common.error.FieldViolation;
import com.wfp.fulfillment.common.security.CurrentUser;
import com.wfp.fulfillment.common.security.Roles;
import com.wfp.fulfillment.inventory.InventoryClient;
import com.wfp.fulfillment.order.dto.CreateOrderRequest;
import com.wfp.fulfillment.order.dto.Recipient;
import com.wfp.fulfillment.readmodel.ProductSummary;
import com.wfp.fulfillment.readmodel.ProductSummaryStore;
import com.wfp.fulfillment.readmodel.TrackingMode;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

/** The rules of UC-FULFILLMENT-001 that are checked before anything is stored. */
class FulfillmentOrderServiceTest {

    private final ProductSummaryStore products = mock(ProductSummaryStore.class);
    private final InventoryClient inventory = mock(InventoryClient.class);
    private final FulfillmentOrderService service =
            new FulfillmentOrderService(null, null, products, null, inventory, null, null, null, null);

    private final UUID sellerId = UUID.randomUUID();
    private final CurrentUser seller = new CurrentUser(UUID.randomUUID(), sellerId, Set.of(Roles.SELLER), Set.of());
    private final UUID first = UUID.randomUUID();
    private final UUID second = UUID.randomUUID();

    private CreateOrderRequest request(UUID bodySellerId, UUID... productIds) {
        var recipient = new Recipient("Testy Exampleton", "+15550100199", "testy@example.test",
                new Recipient.Address("1 Imaginary Lane", null, "Nowhereville", null, null, "US"));
        return new CreateOrderRequest(null, null, recipient,
                List.of(productIds).stream().map(id -> new CreateOrderRequest.Line(id, 2)).toList(), bodySellerId);
    }

    private void own(ProductSummary... summaries) {
        when(products.findOwn(any(), any())).thenReturn(List.of(summaries));
    }

    private static ProductSummary product(UUID id, boolean active) {
        return new ProductSummary(id, "SKU", "Mug", TrackingMode.QUANTITY, active);
    }

    private ApiException refusal(CreateOrderRequest request) {
        return catchThrowableOfType(ApiException.class, () -> service.check(seller, request));
    }

    /** BR-1: only sellers, and only for themselves (E9, E12). */
    @Test
    void onlyTheSellerThemselves() {
        var admin = new CurrentUser(UUID.randomUUID(), sellerId, Set.of(Roles.SELLER, Roles.ADMIN), Set.of());
        CreateOrderRequest request = request(null, first);
        assertThat(catchThrowableOfType(AccessDeniedException.class, () -> service.check(admin, request))).isNotNull();

        assertThat(refusal(request(UUID.randomUUID(), first)).errors()).extracting(FieldViolation::field)
                .containsExactly("sellerId");
        verifyNoInteractions(inventory);
    }

    /** BR-4, BR-5 (E6 to E8): every wrong line is named and inventory is not asked. */
    @Test
    void namesEveryWrongLine() {
        own(product(first, false));

        assertThat(refusal(request(null, first, second)).errors()).extracting(FieldViolation::field)
                .containsExactly("lines[1].productId");
        assertThat(refusal(request(null, first)).code()).isEqualTo("PRODUCT_INACTIVE");
        assertThat(refusal(request(null, first, first)).code()).isEqualTo("DUPLICATE_PRODUCT_LINE");
        verifyNoInteractions(inventory);
    }

    /** E10, TL-32: a shortage belongs to the line that orders the product, whatever the order of the answer. */
    @Test
    void mapsShortagesToTheirLines() {
        own(product(first, true), product(second, true));
        when(inventory.shortages(any(), any(), any())).thenReturn(List.of(
                new InventoryClient.Shortage(second, 2, 0L, "INSUFFICIENT_STOCK"),
                new InventoryClient.Shortage(first, 2, 9L, "NOT_IN_SINGLE_WAREHOUSE")));

        ApiException refused = refusal(request(sellerId, first, second));

        assertThat(refused.code()).isEqualTo("INSUFFICIENT_STOCK");
        assertThat(refused.getMessage()).doesNotContain("together");
        assertThat(refused.errors()).extracting(FieldViolation::field, FieldViolation::code, FieldViolation::message)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("lines[1].quantity", "INSUFFICIENT_STOCK",
                                "requested 2, available in total 0"),
                        org.assertj.core.groups.Tuple.tuple("lines[0].quantity", "NOT_IN_SINGLE_WAREHOUSE",
                                "requested 2, available in total 9"));
    }
}
