package com.wfp.inventory.availability;

import static com.wfp.inventory.availability.dto.ShortageReason.INSUFFICIENT_STOCK;
import static com.wfp.inventory.availability.dto.ShortageReason.NOT_IN_SINGLE_WAREHOUSE;
import static com.wfp.inventory.availability.dto.ShortageReason.PRODUCT_INACTIVE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.wfp.inventory.availability.AvailabilityRepository.Product;
import com.wfp.inventory.availability.AvailabilityRepository.WarehouseStock;
import com.wfp.inventory.availability.dto.AvailabilityCheckRequest;
import com.wfp.inventory.availability.dto.AvailabilityCheckRequest.Line;
import com.wfp.inventory.availability.dto.AvailabilityCheckResponse;
import com.wfp.inventory.availability.dto.AvailabilityCheckResponse.Shortage;
import com.wfp.inventory.common.error.ApiException;
import com.wfp.inventory.common.security.CurrentUser;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** UC-INVENTORY-011, the rules of TL-32 without a database. */
class AvailabilityServiceTest {

    private final AvailabilityRepository repository = mock(AvailabilityRepository.class);
    private final AvailabilityService service = new AvailabilityService(repository);

    private final UUID seller = UUID.randomUUID();
    private final UUID a = UUID.randomUUID();
    private final UUID b = UUID.randomUUID();
    private final UUID p = UUID.randomUUID();
    private final UUID q = UUID.randomUUID();
    private final UUID r = UUID.randomUUID();

    @Test
    void oneWarehouseThatCoversEveryLineIsEnough() {
        known(new Product(p, true), new Product(q, true));
        stock(new WarehouseStock(a, p, 1), new WarehouseStock(b, p, 5), new WarehouseStock(b, q, 2));

        AvailabilityCheckResponse answer = check(new Line(p, 5), new Line(q, 2));

        assertThat(answer.fulfillable()).isTrue();
        assertThat(answer.shortages()).isEmpty();
    }

    /** Precedence: inactive beats short; a product only blocked by the warehouse rule is then not listed. */
    @Test
    void inactiveAndShortProductsSuppressTheSingleWarehouseReason() {
        known(new Product(p, false), new Product(q, true), new Product(r, true));
        stock(new WarehouseStock(a, q, 1), new WarehouseStock(b, r, 9));

        AvailabilityCheckResponse answer = check(new Line(p, 3), new Line(q, 2), new Line(r, 1));

        assertThat(answer.fulfillable()).isFalse();
        assertThat(answer.shortages()).containsExactly(new Shortage(p, 3, 0, PRODUCT_INACTIVE),
                new Shortage(q, 2, 1, INSUFFICIENT_STOCK));
    }

    @Test
    void anInactiveProductWithStockIsStillListedWithItsTotal() {
        known(new Product(p, false));
        stock(new WarehouseStock(a, p, 4), new WarehouseStock(b, p, 3));

        assertThat(check(new Line(p, 1)).shortages()).containsExactly(new Shortage(p, 1, 7, PRODUCT_INACTIVE));
    }

    @Test
    void stockSpreadOverWarehousesListsEveryLine() {
        known(new Product(p, true), new Product(q, true));
        stock(new WarehouseStock(a, p, 2), new WarehouseStock(b, q, 2));

        assertThat(check(new Line(p, 2), new Line(q, 1)).shortages()).containsExactly(
                new Shortage(p, 2, 2, NOT_IN_SINGLE_WAREHOUSE), new Shortage(q, 1, 2, NOT_IN_SINGLE_WAREHOUSE));
    }

    /** E3 and E5: the request is refused before anything is read. */
    @Test
    void aForeignOrMissingSellerIdIsRefused() {
        var lines = List.of(new Line(p, 1));
        assertThatThrownBy(() -> service.check(user(seller, "SELLER"),
                new AvailabilityCheckRequest(UUID.randomUUID(), null, lines)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.errors().getFirst().field())
                        .isEqualTo("sellerId"));
        for (String role : List.of("ADMIN", "SERVICE")) {
            assertThatThrownBy(() -> service.check(user(null, role), new AvailabilityCheckRequest(null, null, lines)))
                    .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("VALIDATION_FAILED"));
        }
        verify(repository, never()).products(any(), any());
    }

    private void known(Product... products) {
        when(repository.products(eq(seller), any())).thenReturn(List.of(products));
    }

    private void stock(WarehouseStock... rows) {
        when(repository.reservableStock(eq(seller), any())).thenReturn(List.of(rows));
    }

    private AvailabilityCheckResponse check(Line... lines) {
        return service.check(user(seller, "SELLER"), new AvailabilityCheckRequest(null, null, List.of(lines)));
    }

    private static CurrentUser user(UUID sellerId, String role) {
        return new CurrentUser(UUID.randomUUID(), sellerId, Set.of(role), Set.of());
    }
}
