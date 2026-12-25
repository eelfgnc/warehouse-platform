package com.wfp.inventory.occupancy;

import com.wfp.inventory.common.error.ApiException;
import com.wfp.inventory.common.security.CurrentUser;
import com.wfp.inventory.occupancy.dto.LocationOccupancyResponse;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * UC-INVENTORY-020: does a location still hold stock? The answer is a snapshot (BR-3). This service never calls
 * another one (BR-4).
 */
@Service
@RequiredArgsConstructor
class LocationOccupancyService {

    private final LocationOccupancyRepository repository;

    @Transactional(readOnly = true)
    public LocationOccupancyResponse occupancy(CurrentUser caller, UUID locationId) {
        requireInScope(caller, locationId);
        var counts = repository.counts(locationId);
        boolean occupied = counts.stockItems() > 0 || counts.units() > 0 || counts.lots() > 0;
        return new LocationOccupancyResponse(locationId, occupied, counts.stockItems(), counts.units(), counts.lots());
    }

    /**
     * {@code SERVICE} and {@code ADMIN} are unrestricted. A location the read model does not know passes: there is
     * nothing to reveal, and the caller has checked its scope itself (A1).
     */
    private void requireInScope(CurrentUser caller, UUID locationId) {
        if (caller.isService()) {
            return;
        }
        var scope = caller.warehouseScope();
        if (repository.warehouseOf(locationId).filter(warehouse -> !scope.canAccess(warehouse)).isPresent()) {
            throw ApiException.notFound("Location " + locationId + " was not found.");
        }
    }
}
