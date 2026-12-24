package com.wfp.inbound.shipment;

import static org.assertj.core.api.Assertions.assertThat;

import com.wfp.inbound.readmodel.ReadModels;
import com.wfp.inbound.readmodel.TrackingMode;
import com.wfp.inbound.shipment.dto.InspectShipmentRequest;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** UC-INBOUND-009: what inspection makes of the request, without a database. */
class InspectionRulesTest {

    @Test
    void uc009_a4_br5_aSerializedLineWithoutUnitsGetsOnePerReceivedUnit() {
        InboundShipment shipment = received(TrackingMode.SERIALIZED, 3);
        UUID line = shipment.getLines().getFirst().getId();

        Map<UUID, InspectionResult> results = InspectionRules.check(shipment, List.of(new InspectShipmentRequest.Line(
                line, 2, 1, List.of(new InspectShipmentRequest.Rejection(RejectionReason.DAMAGED, 1, null)), null,
                null)));

        assertThat(results.get(line).units()).extracting(InspectionResult.Unit::outcome)
                .containsExactly(UnitOutcome.ACCEPTED, UnitOutcome.ACCEPTED, UnitOutcome.REJECTED);
    }

    @Test
    void uc009_br5_aQuantityLineGetsNoUnits() {
        InboundShipment shipment = received(TrackingMode.QUANTITY, 3);
        UUID line = shipment.getLines().getFirst().getId();

        assertThat(InspectionRules.check(shipment,
                        List.of(new InspectShipmentRequest.Line(line, 3, 0, null, null, List.of())))
                .get(line).units()).isEmpty();
    }

    @Test
    void uc009_br2_br6_blankTextsCountAsMissing() {
        assertThat(new InspectShipmentRequest.Rejection(RejectionReason.OTHER, 1, "  ").note()).isNull();
        assertThat(new InspectShipmentRequest.Unit(UnitOutcome.ACCEPTED, " ", null).manufacturerSerial()).isNull();
        assertThat(new InspectShipmentRequest.Unit(UnitOutcome.ACCEPTED, " S1 ", null).manufacturerSerial())
                .isEqualTo("S1");
    }

    private static InboundShipment received(TrackingMode mode, int quantity) {
        var address = new ReadModels.Address("Street 1", null, "Berlin", null, null, "DE");
        var shipment = new InboundShipment("IN-00000001", UUID.randomUUID(),
                new ReadModels.Warehouse(UUID.randomUUID(), address, ZoneOffset.UTC, true), null, UUID.randomUUID(),
                Instant.EPOCH);
        shipment.addLine(new ReadModels.Product(UUID.randomUUID(), shipment.getSellerId(), "SKU", "Name", mode, true),
                quantity, Instant.EPOCH);
        shipment.receive(Map.of(shipment.getLines().getFirst().getId(), quantity), Map.of(), 1, UUID.randomUUID(),
                Instant.EPOCH);
        return shipment;
    }
}
