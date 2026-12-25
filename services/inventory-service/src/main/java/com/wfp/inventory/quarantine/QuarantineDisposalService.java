package com.wfp.inventory.quarantine;

import com.wfp.inventory.common.error.ApiException;
import com.wfp.inventory.common.security.CurrentUser;
import com.wfp.inventory.quarantine.dto.RecordDisposalRequest;
import com.wfp.inventory.quarantine.dto.StaffQuarantineLotDetailResponse;
import com.wfp.inventory.stock.StockRepository;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * UC-INVENTORY-007: staff record, once and for the whole lot, that the goods the seller chose to dispose of are gone.
 * The units become {@code DISPOSED} and the lot leaves the seller's quarantined total; sellable stock does not change,
 * so there is no low stock alert. Locks: the product's stock row, then the lot.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class QuarantineDisposalService {

    private final QuarantineLotRepository lots;
    private final QuarantineLotQueryRepository queries;
    private final StockRepository stock;
    private final QuarantineEvents events;
    private final Clock clock;

    @Transactional
    public StaffQuarantineLotDetailResponse record(CurrentUser user, UUID lotId, RecordDisposalRequest request) {
        // E3: an unknown lot and a lot outside the caller's warehouses are the same 404
        var found = lots.find(lotId)
                .filter(lot -> user.warehouseScope().canAccess(lot.warehouseId()))
                .orElseThrow(() -> ApiException.notFound("Quarantine lot not found."));
        stock.lockProducts(List.of(found.productId()), found.sellerId());
        var lot = lots.lock(lotId);
        if (lot.status() != LotStatus.DISPOSAL_REQUESTED) {
            throw ApiException.conflict("LOT_NOT_AWAITING_DISPOSAL", "The lot is not waiting for its disposal.");
        }
        if (lot.version() != request.version()) {
            throw ApiException.conflict("CONCURRENT_MODIFICATION",
                    "The lot was modified by someone else. Reload it and try again.");
        }
        var disposal = new Disposal(user.userId(), clock.instant().truncatedTo(ChronoUnit.MILLIS), request.note());
        lots.dispose(lotId, disposal);
        lots.disposeUnits(lot, disposal);
        lots.removeFromQuarantined(lot, disposal);
        lots.insertDisposalMovement(lot, disposal);
        events.disposed(lot, disposal);
        return queries.findForStaff(user.warehouseScope(), lotId).orElseThrow();
    }
}
