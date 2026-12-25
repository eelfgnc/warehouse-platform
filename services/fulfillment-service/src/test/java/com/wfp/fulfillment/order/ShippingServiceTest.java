package com.wfp.fulfillment.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import com.wfp.fulfillment.order.dto.ShipOrderRequest;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.test.util.ReflectionTestUtils;

/** The business rules of UC-FULFILLMENT-012 that need no database. */
class ShippingServiceTest {

    /** E3: the entity itself ships a packed order only. */
    @ParameterizedTest
    @EnumSource(mode = EnumSource.Mode.EXCLUDE, names = "PACKED")
    void onlyAPackedOrderCanBeShipped(OrderStatus status) {
        var order = new FulfillmentOrder();
        ReflectionTestUtils.setField(order, "status", status);

        assertThatIllegalStateException()
                .isThrownBy(() -> order.ship("DHL", "TRK-1", UUID.randomUUID(), Instant.now()));
        assertThat(order.getStatus()).isEqualTo(status);
    }

    /** Values are stored without surrounding blanks; a blank one is missing (E1, E2). */
    @Test
    void theRequestIsStripped() {
        var request = new ShipOrderRequest(1L, " \tUPS Ground ", " \n ");

        assertThat(request.carrier()).isEqualTo("UPS Ground");
        assertThat(request.trackingNumber()).isNull();
    }
}
