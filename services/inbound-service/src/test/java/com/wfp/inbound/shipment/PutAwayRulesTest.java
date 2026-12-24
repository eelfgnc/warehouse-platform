package com.wfp.inbound.shipment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.InstanceOfAssertFactories.type;

import com.wfp.inbound.common.error.ApiException;
import com.wfp.inbound.readmodel.ReadModels;
import com.wfp.inbound.readmodel.TrackingMode;
import com.wfp.inbound.shipment.dto.PutAwayRequest;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** UC-INBOUND-010: which put-away requests fit a shipment, and what they change, without a database. */
class PutAwayRulesTest {

    private final UUID shelf = UUID.randomUUID();
    private final UUID otherShelf = UUID.randomUUID();
    private final Set<UUID> storage = Set.of(shelf, otherShelf);

    @Test
    void uc010_e6_br3_theItemsOfALineCountTogether() {
        InboundShipment shipment = inspected(TrackingMode.QUANTITY, 10);

        rejected(shipment, "PUT_AWAY_EXCEEDS_ACCEPTED", "items[1].quantity",
                item(shipment, shelf, 6), item(shipment, otherShelf, 5));
        rejected(shipment, "PUT_AWAY_EXCEEDS_ACCEPTED", "items[0].quantity",
                item(shipment, shelf, Integer.MAX_VALUE), item(shipment, otherShelf, Integer.MAX_VALUE));
        assertThat(PutAwayRules.check(shipment, List.of(item(shipment, shelf, 6), item(shipment, otherShelf, 4)),
                storage)).extracting(PutAwayPlacement::quantity).containsExactly(6, 4);
    }

    @Test
    void uc010_br4_br9_od2_serializedItemsAreNamedByTrimmedBarcodes() {
        InboundShipment shipment = inspected(TrackingMode.SERIALIZED, 2);
        UUID line = shipment.getLines().getFirst().getId();

        var placements = PutAwayRules.check(shipment,
                List.of(new PutAwayRequest.Item(line, shelf, 2, List.of(" IU1 ", "IU0\n"))), storage);

        assertThat(placements.getFirst().quantity()).isEqualTo(2);
        assertThat(placements.getFirst().units()).extracting(InboundUnit::getBarcode).containsExactly("IU1", "IU0");
        rejected(shipment, "VALIDATION_FAILED", "items[0].quantity",
                new PutAwayRequest.Item(line, shelf, 1, List.of("IU0", "IU1")));
        rejected(shipment, "UNKNOWN_UNIT_BARCODE", "items[0].unitBarcodes[0]",
                new PutAwayRequest.Item(line, shelf, null, List.of("iu0")));
    }

    @Test
    void uc010_br6_a4_completedOnceEverythingAcceptedIsPlaced() {
        InboundShipment shipment = inspected(TrackingMode.QUANTITY, 3);
        UUID user = UUID.randomUUID();

        shipment.putAway(PutAwayRules.check(shipment, List.of(item(shipment, shelf, 2)), storage), user,
                Instant.EPOCH);
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.INSPECTED);
        assertThat(shipment.getCompletedAt()).isNull();

        shipment.putAway(PutAwayRules.check(shipment, List.of(item(shipment, shelf, 1)), storage), user,
                Instant.EPOCH);
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.COMPLETED);
        assertThat(shipment.getCompletedByUserId()).isEqualTo(user);
        assertThat(shipment.getPutAways()).hasSize(2);
    }

    private void rejected(InboundShipment shipment, String code, String field, PutAwayRequest.Item... items) {
        assertThatThrownBy(() -> PutAwayRules.check(shipment, List.of(items), storage))
                .asInstanceOf(type(ApiException.class)).satisfies(e -> {
                    assertThat(e.code()).isEqualTo(code);
                    assertThat(e.errors().getFirst().field()).isEqualTo(field);
                });
    }

    private static PutAwayRequest.Item item(InboundShipment shipment, UUID location, int quantity) {
        return new PutAwayRequest.Item(shipment.getLines().getFirst().getId(), location, quantity, null);
    }

    /** One line, everything accepted; serialized units have the barcodes IU0, IU1, ... */
    private static InboundShipment inspected(TrackingMode mode, int quantity) {
        var address = new ReadModels.Address("Street 1", null, "Berlin", null, null, "DE");
        var shipment = new InboundShipment("IN-00000001", UUID.randomUUID(),
                new ReadModels.Warehouse(UUID.randomUUID(), address, ZoneOffset.UTC, true), null, UUID.randomUUID(),
                Instant.EPOCH);
        shipment.addLine(new ReadModels.Product(UUID.randomUUID(), shipment.getSellerId(), "SKU", "Name", mode, true),
                quantity, Instant.EPOCH);
        UUID line = shipment.getLines().getFirst().getId();
        shipment.receive(Map.of(line, quantity), Map.of(), 1, UUID.randomUUID(), Instant.EPOCH);
        var units = mode == TrackingMode.SERIALIZED
                ? java.util.Collections.nCopies(quantity, new InspectionResult.Unit(UnitOutcome.ACCEPTED, null, null))
                : List.<InspectionResult.Unit>of();
        Iterator<String> barcodes = java.util.stream.IntStream.range(0, units.size()).mapToObj(i -> "IU" + i)
                .iterator();
        shipment.inspect(Map.of(line, new InspectionResult(quantity, 0, List.of(), List.of(), units)), barcodes, null,
                UUID.randomUUID(), Instant.EPOCH);
        return shipment;
    }
}
