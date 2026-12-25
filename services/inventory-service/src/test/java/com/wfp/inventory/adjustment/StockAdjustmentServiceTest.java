package com.wfp.inventory.adjustment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.wfp.inventory.stock.StockRowRepository.Item;
import com.wfp.inventory.stock.StockRowRepository.Location;
import com.wfp.inventory.stock.StockRowRepository.Product;
import com.wfp.inventory.stock.StockRowRepository.Unit;
import com.wfp.inventory.adjustment.dto.CreateStockAdjustmentRequest;
import com.wfp.inventory.adjustment.dto.RequestedReason;
import com.wfp.inventory.attachment.AttachmentClient;
import com.wfp.inventory.common.error.ApiException;
import com.wfp.inventory.common.security.CurrentUser;
import com.wfp.inventory.common.security.WarehouseScope;
import com.wfp.inventory.quarantine.DamagedLotService;
import com.wfp.inventory.readmodel.LocationType;
import com.wfp.inventory.readmodel.TrackingMode;
import com.wfp.inventory.stock.StockRepository;
import com.wfp.inventory.stock.StockRowRepository;
import com.wfp.inventory.unit.UnitStatus;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** UC-INVENTORY-008: the order of the checks on serialized units (E7, E8, E11). */
class StockAdjustmentServiceTest {

    private final UUID productId = UUID.randomUUID();
    private final UUID locationId = UUID.randomUUID();
    private final UUID warehouseId = UUID.randomUUID();
    private final StockAdjustmentRepository repository = mock(StockAdjustmentRepository.class);
    private final StockRowRepository rows = mock(StockRowRepository.class);
    private final StockAdjustmentEvents events = mock(StockAdjustmentEvents.class);
    private final CurrentUser user = mock(CurrentUser.class);
    private final StockAdjustmentService service = new StockAdjustmentService(repository,
            mock(StockAdjustmentQueryRepository.class), mock(StockRepository.class), rows, events,
            mock(DamagedLotService.class), mock(AttachmentClient.class), Clock.systemUTC());

    @Test
    void anUnknownBarcodeIsReportedBeforeAReservedUnit() {
        given(unit("IU1", UnitStatus.RESERVED, warehouseId, locationId));

        assertRejected(RequestedReason.LOST, "UNKNOWN_UNIT_BARCODE", "IU1", "IU2");
        assertRejected(RequestedReason.LOST, "RESERVED_STOCK_PROTECTED", "IU1");
    }

    @Test
    void aReservedUnitOfAnotherLocationIsNotAtThisOne() {
        given(unit("IU1", UnitStatus.RESERVED, warehouseId, UUID.randomUUID()));

        assertRejected(RequestedReason.LOST, "UNKNOWN_UNIT_BARCODE", "IU1");
    }

    /** Every status but LOST cannot be found; a lost unit only in its own warehouse (PO-7). */
    @Test
    void onlyALostUnitOfTheWarehouseIsFound() {
        for (UnitStatus status : UnitStatus.values()) {
            if (status != UnitStatus.LOST) {
                given(unit("IU1", status, warehouseId, locationId));
                assertRejected(RequestedReason.FOUND, "UNKNOWN_UNIT_BARCODE", "IU1");
            }
        }
        given(unit("IU1", UnitStatus.LOST, UUID.randomUUID(), null));
        assertRejected(RequestedReason.FOUND, "UNIT_WAREHOUSE_MISMATCH", "IU1");
    }

    /** Only an available unit can be lost. */
    @Test
    void noOtherStatusIsLost() {
        for (UnitStatus status : UnitStatus.values()) {
            if (status != UnitStatus.AVAILABLE && status != UnitStatus.RESERVED) {
                given(unit("IU1", status, warehouseId, locationId));
                assertRejected(RequestedReason.LOST, "UNKNOWN_UNIT_BARCODE", "IU1");
            }
        }
    }

    private void given(Unit... units) {
        when(user.warehouseScope()).thenReturn(WarehouseScope.of(List.of(warehouseId)));
        when(rows.product(productId))
                .thenReturn(Optional.of(new Product(UUID.randomUUID(), "SKU", TrackingMode.SERIALIZED)));
        when(rows.location(locationId))
                .thenReturn(Optional.of(new Location(warehouseId, "A-01", LocationType.STORAGE, true)));
        when(rows.lockItem(locationId, productId))
                .thenReturn(Optional.of(new Item(UUID.randomUUID(), 5, 0)));
        when(rows.lockUnits(any(), any())).thenReturn(List.of(units));
    }

    private void assertRejected(RequestedReason reason, String code, String... barcodes) {
        var request = new CreateStockAdjustmentRequest(productId, locationId, reason, null, List.of(barcodes), "n",
                null, null, null, null);
        assertThatThrownBy(() -> service.create(user, request))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(code));
        verify(repository, never()).insert(any());
    }

    private static Unit unit(String barcode, UnitStatus status, UUID warehouse, UUID location) {
        return new Unit(UUID.randomUUID(), barcode, null, status, warehouse, location);
    }
}
