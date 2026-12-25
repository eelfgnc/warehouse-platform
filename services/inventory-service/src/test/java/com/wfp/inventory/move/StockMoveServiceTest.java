package com.wfp.inventory.move;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.wfp.inventory.common.audit.AuditEventPublisher;
import com.wfp.inventory.common.error.ApiException;
import com.wfp.inventory.common.security.CurrentUser;
import com.wfp.inventory.common.security.WarehouseScope;
import com.wfp.inventory.move.dto.CreateStockMoveRequest;
import com.wfp.inventory.readmodel.LocationType;
import com.wfp.inventory.readmodel.TrackingMode;
import com.wfp.inventory.stock.StockRepository;
import com.wfp.inventory.stock.StockRowRepository;
import com.wfp.inventory.stock.StockRowRepository.Item;
import com.wfp.inventory.stock.StockRowRepository.Location;
import com.wfp.inventory.stock.StockRowRepository.Product;
import com.wfp.inventory.stock.StockRowRepository.Unit;
import com.wfp.inventory.unit.UnitStatus;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** UC-INVENTORY-021 E5 to E7: what may leave the source. */
class StockMoveServiceTest {

    private final UUID productId = UUID.randomUUID();
    private final UUID from = UUID.randomUUID();
    private final UUID to = UUID.randomUUID();
    private final UUID warehouseId = UUID.randomUUID();
    private final StockMoveRepository moves = mock(StockMoveRepository.class);
    private final StockRowRepository rows = mock(StockRowRepository.class);
    private final CurrentUser user = mock(CurrentUser.class);
    private final StockMoveService service = new StockMoveService(moves, mock(StockMoveQueryRepository.class),
            mock(StockRepository.class), rows, mock(AuditEventPublisher.class), Clock.systemUTC());

    @Test
    void onlyAvailableStockOfTheSourceMoves() {
        given(TrackingMode.QUANTITY, new Item(UUID.randomUUID(), 10, 3));

        assertRejected(11, null, "NEGATIVE_STOCK_NOT_ALLOWED");
        assertRejected(8, null, "RESERVED_STOCK_PROTECTED");
    }

    @Test
    void everyStatusButAvailableIsRefused() {
        given(TrackingMode.SERIALIZED, new Item(UUID.randomUUID(), 5, 0));
        for (UnitStatus status : UnitStatus.values()) {
            if (status == UnitStatus.AVAILABLE) {
                continue;
            }
            unit(status, from);
            assertRejected(null, List.of("IU1"),
                    status == UnitStatus.RESERVED ? "RESERVED_STOCK_PROTECTED" : "UNKNOWN_UNIT_BARCODE");
        }
        unit(UnitStatus.RESERVED, to);
        assertRejected(null, List.of("IU1"), "UNKNOWN_UNIT_BARCODE");
        unit(UnitStatus.RESERVED, from);
        assertRejected(null, List.of("IU1", "IU2"), "UNKNOWN_UNIT_BARCODE");
    }

    private void given(TrackingMode mode, Item source) {
        when(user.warehouseScope()).thenReturn(WarehouseScope.of(List.of(warehouseId)));
        when(rows.product(productId)).thenReturn(Optional.of(new Product(UUID.randomUUID(), "SKU", mode)));
        var location = Optional.of(new Location(warehouseId, "A-01", LocationType.STORAGE, true));
        when(rows.location(from)).thenReturn(location);
        when(rows.location(to)).thenReturn(location);
        when(rows.lockItems(productId, List.of(from, to))).thenReturn(Map.of(from, source));
    }

    private void unit(UnitStatus status, UUID location) {
        when(rows.lockUnits(any(), any()))
                .thenReturn(List.of(new Unit(UUID.randomUUID(), "IU1", null, status, warehouseId, location)));
    }

    private void assertRejected(Integer quantity, List<String> barcodes, String code) {
        var request = new CreateStockMoveRequest(productId, from, to, quantity, barcodes, null);
        assertThatThrownBy(() -> service.create(user, request))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code())
                        .isEqualTo(code));
        verify(moves, never()).insert(any());
    }
}
