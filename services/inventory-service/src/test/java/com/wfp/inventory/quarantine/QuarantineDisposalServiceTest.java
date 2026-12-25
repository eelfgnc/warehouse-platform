package com.wfp.inventory.quarantine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.wfp.inventory.common.error.ApiException;
import com.wfp.inventory.common.security.CurrentUser;
import com.wfp.inventory.common.security.Roles;
import com.wfp.inventory.quarantine.dto.RecordDisposalRequest;
import com.wfp.inventory.readmodel.TrackingMode;
import com.wfp.inventory.stock.StockRepository;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** UC-INVENTORY-007: the order of the checks and what a refused disposal leaves untouched. */
class QuarantineDisposalServiceTest {

    private final QuarantineLotRepository lots = mock(QuarantineLotRepository.class);
    private final QuarantineLotQueryRepository queries = mock(QuarantineLotQueryRepository.class);
    private final StockRepository stock = mock(StockRepository.class);
    private final QuarantineEvents events = mock(QuarantineEvents.class);
    private final QuarantineDisposalService service =
            new QuarantineDisposalService(lots, queries, stock, events, Clock.systemUTC());

    private final UUID lotId = UUID.randomUUID();
    private final UUID warehouse = UUID.randomUUID();
    private final UUID product = UUID.randomUUID();
    private final UUID seller = UUID.randomUUID();
    private final CurrentUser worker = new CurrentUser(UUID.randomUUID(), null, Set.of(Roles.WAREHOUSE_WORKER),
            Set.of(warehouse));

    /** E3: the scope is checked before anything is locked. */
    @Test
    void aLotOutsideTheScopeIsNotFoundAndNothingIsLocked() {
        when(lots.find(lotId)).thenReturn(Optional.of(lot(LotStatus.DISPOSAL_REQUESTED, UUID.randomUUID())));

        assertCode(0, "RESOURCE_NOT_FOUND");

        verify(lots).find(lotId);
        verifyNoMoreInteractions(lots);
        verifyNoInteractions(stock, events, queries);
    }

    /** E4, BR-1, BR-2: the status is checked under the locks, product first, and before the version. */
    @ParameterizedTest
    @EnumSource(value = LotStatus.class, mode = EnumSource.Mode.EXCLUDE, names = "DISPOSAL_REQUESTED")
    void onlyALotAwaitingDisposalIsDisposed(LotStatus status) {
        var lot = lot(status, warehouse);
        when(lots.find(lotId)).thenReturn(Optional.of(lot));
        when(lots.lock(lotId)).thenReturn(lot);

        assertCode(99, "LOT_NOT_AWAITING_DISPOSAL");

        var order = inOrder(stock, lots);
        order.verify(stock).lockProducts(List.of(product), seller);
        order.verify(lots).lock(lotId);
        assertNothingWritten();
    }

    /** E5. */
    @Test
    void anOutdatedVersionIsAConflict() {
        var lot = lot(LotStatus.DISPOSAL_REQUESTED, warehouse);
        when(lots.find(lotId)).thenReturn(Optional.of(lot));
        when(lots.lock(lotId)).thenReturn(lot);

        assertCode(0, "CONCURRENT_MODIFICATION");

        assertNothingWritten();
    }

    /** BR-5: the note shows up in no {@code toString}; a blank one counts as none. */
    @Test
    void theNoteIsKeptOutOfToString() {
        var request = new RecordDisposalRequest(1L, "crushed in bay 4");

        assertThat(request.toString()).doesNotContain("crushed");
        assertThat(new Disposal(worker.userId(), Clock.systemUTC().instant(), request.note()).toString())
                .doesNotContain("crushed");
        assertThat(new RecordDisposalRequest(1L, "   ").note()).isNull();
    }

    private void assertCode(long version, String code) {
        assertThatThrownBy(() -> service.record(worker, lotId, new RecordDisposalRequest(version, null)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(code));
    }

    private void assertNothingWritten() {
        verify(lots).find(lotId);
        verify(lots).lock(lotId);
        verifyNoMoreInteractions(lots);
        verifyNoInteractions(events, queries);
    }

    private QuarantineLotRepository.Lot lot(LotStatus status, UUID warehouseId) {
        return new QuarantineLotRepository.Lot(lotId, "QL-00000001", seller, warehouseId, UUID.randomUUID(), product,
                "SKU-1", TrackingMode.QUANTITY, 3, LotSource.INSPECTION, UUID.randomUUID(), "IN-00000001", null,
                status, 1);
    }
}
