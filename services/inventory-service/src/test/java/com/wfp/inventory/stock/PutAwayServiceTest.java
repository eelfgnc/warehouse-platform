package com.wfp.inventory.stock;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.wfp.inventory.common.inbox.NonRetryableEventException;
import com.wfp.inventory.readmodel.TrackingMode;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** UC-INVENTORY-013, which errors are retried (E1, TL-9) and which are not. */
class PutAwayServiceTest {

    private final StockRepository stock = mock(StockRepository.class);
    private final PutAwayService service = new PutAwayService(stock);

    private final UUID seller = UUID.randomUUID();
    private final UUID warehouse = UUID.randomUUID();
    private final UUID product = UUID.randomUUID();
    private final UUID location = UUID.randomUUID();

    @Test
    void anUnknownLocationIsRetryableAndChangesNothing() {
        when(stock.warehouseOfLocation(location)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.apply(event())).isInstanceOf(IllegalStateException.class);
        verify(stock, never()).lockProducts(any(), any());
    }

    @Test
    void anUnknownProductIsRetryableAndChangesNothing() {
        when(stock.warehouseOfLocation(location)).thenReturn(Optional.of(warehouse));
        when(stock.sellerOfProduct(product)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.apply(event())).isInstanceOf(IllegalStateException.class);
        verify(stock, never()).lockProducts(any(), any());
    }

    @Test
    void aLocationOfAnotherWarehouseIsNotRetried() {
        when(stock.warehouseOfLocation(location)).thenReturn(Optional.of(UUID.randomUUID()));

        assertThatThrownBy(() -> service.apply(event())).isInstanceOf(NonRetryableEventException.class);
    }

    @Test
    void aProductOfAnotherSellerIsNotRetried() {
        when(stock.warehouseOfLocation(location)).thenReturn(Optional.of(warehouse));
        when(stock.sellerOfProduct(product)).thenReturn(Optional.of(UUID.randomUUID()));

        assertThatThrownBy(() -> service.apply(event())).isInstanceOf(NonRetryableEventException.class);
    }

    private PutAwayRecorded event() {
        return new PutAwayRecorded(UUID.randomUUID(), seller, warehouse,
                List.of(new PutAwayRecorded.Item(product, TrackingMode.QUANTITY, location, 1, null)), Instant.now());
    }
}
