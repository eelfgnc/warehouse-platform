package com.wfp.inbound.shipment;

import static org.assertj.core.api.Assertions.assertThat;

import com.wfp.inbound.readmodel.ReadModels;
import com.wfp.inbound.readmodel.TrackingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** UC-INBOUND-008 criterion 2 and BR-3: only a quantity that differs from the expected one is a discrepancy. */
class InboundShipmentReceiptTest {

    private static final Instant NOW = Instant.parse("2026-01-10T10:00:00Z");

    @ParameterizedTest
    @CsvSource({"5,3,2,false", "5,3,0,false", "5,3,9,false", "4,3,2,true", "5,4,2,true", "0,0,2,true", "3,5,2,true"})
    void uc008_ac2_br3_discrepancyComesFromTheLinesOnly(int first, int second, int packages, boolean expected) {
        var warehouse = new ReadModels.Warehouse(UUID.randomUUID(),
                new ReadModels.Address("Street 1", null, "Berlin", null, null, "DE"), ZoneOffset.UTC, true);
        var shipment = new InboundShipment("IN-00000001", UUID.randomUUID(), warehouse, LocalDate.EPOCH,
                UUID.randomUUID(), NOW);
        shipment.addLine(product("A"), 5, NOW);
        shipment.addLine(product("B"), 3, NOW);
        shipment.addPackage(null, null, NOW);
        UUID box = shipment.getPackages().getFirst().getId();
        UUID staff = UUID.randomUUID();

        shipment.receive(Map.of(shipment.getLines().get(0).getId(), first, shipment.getLines().get(1).getId(), second),
                Map.of(box, List.of(PackageFlag.DAMAGED_PACKAGING)), packages, staff, NOW);

        assertThat(shipment.getHasDiscrepancy()).isEqualTo(expected);
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.RECEIVED);
        assertThat(shipment.getReceivedByUserId()).isEqualTo(staff);
        assertThat(shipment.getReceivedAt()).isEqualTo(NOW);
        assertThat(shipment.getPackagesReceivedCount()).isEqualTo(packages);
        assertThat(shipment.getPackages().getFirst().getReceiptFlags()).containsExactly("DAMAGED_PACKAGING");
    }

    private static ReadModels.Product product(String sku) {
        return new ReadModels.Product(UUID.randomUUID(), UUID.randomUUID(), sku, sku, TrackingMode.QUANTITY, true);
    }
}
