package com.wfp.fulfillment.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import com.wfp.fulfillment.order.dto.CancellationReasonCode;
import com.wfp.fulfillment.order.dto.Recipient;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.util.ReflectionTestUtils;

/** The cancellation rules of UC-FULFILLMENT-003 (BR-1 to BR-4), for every status. */
class FulfillmentOrderCancellationTest {

    private static final UUID USER = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-24T10:00:00Z");

    @ParameterizedTest
    @CsvSource({
            "STANDARD,         AWAITING_RESERVATION, true,  true",
            "STANDARD,         ON_HOLD,              true,  true",
            "STANDARD,         READY_FOR_PICKING,    true,  true",
            "STANDARD,         PICKING,              false, true",
            "STANDARD,         PICKED,               false, false",
            "STANDARD,         PACKED,               false, false",
            "STANDARD,         SHIPPED,              false, false",
            "STANDARD,         CANCELLED,            false, false",
            "RETURN_TO_SELLER, READY_FOR_PICKING,    false, false",
            "RETURN_TO_SELLER, PICKING,              false, false",
            "RETURN_TO_SELLER, PICKED,               false, false",
            "RETURN_TO_SELLER, PACKED,               false, false",
            "RETURN_TO_SELLER, SHIPPED,              false, false"})
    void sellersAndStaffHaveTheirOwnLimit(OrderType type, OrderStatus status, boolean seller, boolean staff) {
        assertThat(order(type, status).cancellableBySeller()).isEqualTo(seller);
        assertThat(order(type, status).cancellableByStaff()).isEqualTo(staff);

        FulfillmentOrder bySeller = order(type, status);
        if (seller) {
            bySeller.cancelBySeller("why", USER, "SELLER", NOW);
            assertThat(bySeller.getStatus()).isEqualTo(OrderStatus.CANCELLED);
            assertThat(bySeller.getCancelledFromStatus()).isEqualTo(status);
            assertThat(bySeller.getCancellationReason()).isEqualTo("why");
        } else {
            assertThatIllegalStateException().isThrownBy(() -> bySeller.cancelBySeller(null, USER, "SELLER", NOW));
            assertThat(bySeller.getStatus()).isEqualTo(status);
        }

        FulfillmentOrder byStaff = order(type, status);
        if (staff) {
            byStaff.cancelByStaff(CancellationReasonCode.OTHER, "note", USER, "ADMIN", NOW);
            assertThat(byStaff.getCancellationReasonCode()).isEqualTo("OTHER");
            assertThat(byStaff.getCancellationNote()).isEqualTo("note");
            assertThat(byStaff.getCancellationReason()).isNull();
            assertThat(byStaff.getCancelledBy()).isEqualTo(USER);
            assertThat(byStaff.getCancelledAt()).isEqualTo(NOW);
        } else {
            assertThatIllegalStateException().isThrownBy(
                    () -> byStaff.cancelByStaff(CancellationReasonCode.OTHER, null, USER, "ADMIN", NOW));
            assertThat(byStaff.getStatus()).isEqualTo(status);
        }
    }

    private static FulfillmentOrder order(OrderType type, OrderStatus status) {
        var address = new Recipient.Address("1 Imaginary Lane", null, "Nowhereville", null, null, "US");
        FulfillmentOrder order = FulfillmentOrder.standard("FO-00000001", UUID.randomUUID(), null, null,
                new Recipient("Testy", "+15550100199", "testy@example.test", address), USER, NOW);
        ReflectionTestUtils.setField(order, "type", type);
        ReflectionTestUtils.setField(order, "status", status);
        return order;
    }
}
