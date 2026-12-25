package com.wfp.activity.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wfp.activity.common.inbox.IdempotentConsumer;
import com.wfp.activity.common.inbox.IncomingEvent;
import com.wfp.activity.common.inbox.NonRetryableEventException;
import com.wfp.activity.notification.NotificationEvents.Event;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.json.JsonMapper;

/** UC-ACTIVITY-004: which event notifies whom with which text. No Spring, Kafka or database. */
class NotificationTemplateTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final IdempotentConsumer INBOX = new IdempotentConsumer(null, JSON);
    private static final NotificationTexts TEXTS = new NotificationTexts();

    private record Rendered(NotificationDraft draft, String title, String body) {
    }

    private static Optional<NotificationDraft> draft(Event event) {
        var incoming = new IncomingEvent(UUID.randomUUID(), event.type(), "/test", null, null, null,
                JSON.readTree(event.data()));
        return switch (event.topic()) {
            case SellerApplicationNotificationListener.TOPIC ->
                    new SellerApplicationNotificationListener(null, INBOX).draft(incoming);
            case InboundShipmentNotificationListener.TOPIC ->
                    new InboundShipmentNotificationListener(null, INBOX).draft(incoming);
            case StockNotificationListener.TOPIC -> new StockNotificationListener(null, INBOX, TEXTS).draft(incoming);
            case QuarantineLotNotificationListener.TOPIC ->
                    new QuarantineLotNotificationListener(null, INBOX, null, null, null).draft(incoming);
            case FulfillmentOrderNotificationListener.TOPIC ->
                    new FulfillmentOrderNotificationListener(null, INBOX, TEXTS).draft(incoming);
            default -> throw new IllegalArgumentException(event.topic());
        };
    }

    private static Rendered render(Event event) {
        NotificationDraft draft = draft(event).orElseThrow();
        return new Rendered(draft, TEXTS.title(draft), TEXTS.body(draft));
    }

    static Stream<Arguments> expected() {
        Audience seller = Audience.seller(NotificationEvents.SELLER);
        Audience applicant = Audience.user(NotificationEvents.APPLICANT);
        return Stream.of(
                Arguments.of(NotificationEvents.submitted(), NotificationType.SELLER_APPLICATION_SUBMITTED,
                        Audience.admins(), "New seller application",
                        "Acme Trading (TR) applied to become a seller."),
                Arguments.of(NotificationEvents.approved(), NotificationType.SELLER_APPLICATION_APPROVED, applicant,
                        "Your seller application was approved",
                        "The seller application for Acme Trading was approved."),
                Arguments.of(NotificationEvents.rejected(), NotificationType.SELLER_APPLICATION_REJECTED, applicant,
                        "Your seller application was rejected",
                        "You may apply again. Reason for the rejection: The tax number is missing."),
                Arguments.of(NotificationEvents.received(), NotificationType.INBOUND_COUNT_DIFFERENCE, seller,
                        "Counted quantities differ",
                        "The counted quantities of inbound shipment IN-000042 differ from the announced quantities."),
                Arguments.of(NotificationEvents.completed(), NotificationType.INBOUND_COMPLETED, seller,
                        "Inbound shipment completed", "Inbound shipment IN-000042 is completed. The accepted items "
                                + "are now available in your stock."),
                Arguments.of(NotificationEvents.lotCreated(), NotificationType.QUARANTINE_DECISION_NEEDED, seller,
                        "Decision needed", "Quarantine lot QL-000007 needs your decision: 3 x SKU-1 rejected at "
                                + "inspection of shipment IN-000042."),
                Arguments.of(NotificationEvents.lotCreated()
                                .with("\"sourceType\":\"INSPECTION\"", "\"sourceType\":\"ADJUSTMENT\""),
                        NotificationType.QUARANTINE_DECISION_NEEDED, seller, "Decision needed",
                        "Quarantine lot QL-000007 needs your decision: 3 x SKU-1 found damaged."),
                Arguments.of(NotificationEvents.lotDisposed(), NotificationType.QUARANTINE_LOT_DISPOSED, seller,
                        "Quarantine lot disposed", "Quarantine lot QL-000007 was disposed of: 3 x SKU-1."),
                Arguments.of(NotificationEvents.lowStock(), NotificationType.LOW_STOCK, seller, "Low stock",
                        "Stock of SKU-1 is low: 2 available, threshold 10."),
                Arguments.of(NotificationEvents.adjusted(), NotificationType.STOCK_ADJUSTED, seller, "Stock adjusted",
                        "The total stock of SKU-1 changed by -2. Reason: damaged. Note: Two boxes were crushed."),
                Arguments.of(NotificationEvents.adjusted()
                                .with("\"sellerNote\":\"Two boxes were crushed.\",", "")
                                .with("\"quantityDelta\":-2", "\"quantityDelta\":4")
                                .with("\"reasonCode\":\"DAMAGED\"", "\"reasonCode\":\"FOUND\""),
                        NotificationType.STOCK_ADJUSTED, seller, "Stock adjusted",
                        "The total stock of SKU-1 changed by +4. Reason: found."),
                Arguments.of(NotificationEvents.onHold(), NotificationType.FULFILLMENT_ORDER_ON_HOLD, seller,
                        "Order on hold",
                        "Order FO-000009 is on hold: not enough stock. Affected SKUs: SKU-1, SKU-2"),
                Arguments.of(NotificationEvents.shipped(), NotificationType.FULFILLMENT_ORDER_SHIPPED, seller,
                        "Order shipped", "Order FO-000009 was shipped with Speedy, tracking number TRK-123."),
                // UC-ACTIVITY-004 AC1: return-to-seller orders too
                Arguments.of(NotificationEvents.shipped().with("STANDARD", "RETURN_TO_SELLER"),
                        NotificationType.FULFILLMENT_ORDER_SHIPPED, seller, "Order shipped",
                        "Order FO-000009 was shipped with Speedy, tracking number TRK-123."));
    }

    /** UC-ACTIVITY-004 trigger table: type, audience, link, business time and content of every row. */
    @ParameterizedTest
    @MethodSource("expected")
    void uc004_eachEventNotifiesItsAudienceWithTheRequiredContent(Event event, NotificationType type,
                                                                  Audience audience, String title, String body) {
        Rendered rendered = render(event);

        assertThat(rendered.draft().type()).isEqualTo(type);
        assertThat(rendered.draft().audience()).isEqualTo(audience);
        assertThat(rendered.draft().linkId()).isEqualTo(NotificationEvents.RESOURCE);
        assertThat(rendered.draft().occurredAt()).isEqualTo(Instant.parse("2026-12-24T09:00:00Z"));
        assertThat(rendered.title()).isEqualTo(title);
        assertThat(rendered.body()).isEqualTo(body);
    }

    /** UC-ACTIVITY-004 AC5, AC6, BR-3, BR-3a: no warehouse data and no staff note in any text outside Admin ones. */
    @ParameterizedTest
    @MethodSource("expected")
    void uc004_ac6_textsContainNoWarehouseData(Event event, NotificationType type, Audience audience, String title,
                                               String body) {
        Rendered rendered = render(event);

        assertThat(rendered.title() + " " + rendered.body())
                .doesNotContain(NotificationEvents.forbidden().toArray(String[]::new));
    }

    @Test
    void uc004_ac3_receiptWithoutDiscrepancyNotifiesNobody() {
        assertThat(draft(NotificationEvents.received()
                .with("\"hasDiscrepancy\":true", "\"hasDiscrepancy\":false"))).isEmpty();
    }

    @Test
    void uc004_otherEventTypesOfTheTopicsNotifyNobody() {
        Stream.of(NotificationEvents.approved(), NotificationEvents.received(), NotificationEvents.adjusted(),
                        NotificationEvents.lotCreated(), NotificationEvents.shipped())
                .map(e -> new Event(e.topic(), "inventory.QuarantineDispositionDecided.v1", "{}"))
                .forEach(e -> assertThat(draft(e)).isEmpty());
    }

    static Stream<Event> invalid() {
        return Stream.of(
                NotificationEvents.submitted().with("\"companyName\":\"Acme Trading\",", ""),
                NotificationEvents.submitted().with("\"country\":\"TR\"", "\"country\":\" \""),
                NotificationEvents.approved().with("\"applicantUserId\"", "\"other\""),
                NotificationEvents.rejected().with("\"reason\"", "\"other\""),
                NotificationEvents.received().with("\"sellerId\"", "\"other\""),
                NotificationEvents.received().with("\"hasDiscrepancy\":true,", ""),
                NotificationEvents.completed().with("\"shipmentId\"", "\"other\""),
                NotificationEvents.completed().with("\"completedAt\"", "\"other\""),
                NotificationEvents.completed().with("2026-12-24T09:00:00.000Z", "yesterday"),
                NotificationEvents.completed().with("2026-12-24T09:00:00.000Z", "+20000-01-01T00:00:00Z"),
                NotificationEvents.lotCreated().with("\"sourceShipmentNumber\"", "\"other\""),
                NotificationEvents.lotCreated().with("\"sourceType\":\"INSPECTION\"", "\"sourceType\":\"RECALL\""),
                NotificationEvents.lotCreated().with("\"quantity\":3,\"units\"", "\"units\""),
                NotificationEvents.lotDisposed().with("\"lotId\"", "\"other\""),
                NotificationEvents.adjusted().with("\"reasonCode\":\"DAMAGED\"", "\"reasonCode\":\"STOLEN\""),
                NotificationEvents.adjusted().with("\"quantityDelta\":-2,", ""),
                NotificationEvents.lowStock().with("\"productId\"", "\"other\""),
                NotificationEvents.lowStock().with("\"threshold\":10,", ""),
                NotificationEvents.onHold().with("\"reason\":\"INSUFFICIENT_STOCK\",\"shortages\"",
                        "\"reason\":\"WEATHER\",\"shortages\""),
                NotificationEvents.onHold().with("\"sku\":\"SKU-2\",", ""),
                NotificationEvents.shipped().with("\"trackingNumber\"", "\"other\""),
                NotificationEvents.shipped().with("\"carrier\":\"Speedy\"", "\"carrier\":null"),
                NotificationEvents.shipped().with("\"orderId\"", "\"other\""));
    }

    /** UC-ACTIVITY-004 E1: a missing or unusable field is never retried (TL-9). */
    @ParameterizedTest
    @MethodSource("invalid")
    void uc004_e1_unusablePayloadIsNonRetryable(Event event) {
        assertThatThrownBy(() -> draft(event)).isInstanceOf(NonRetryableEventException.class);
    }

    /** UC-ACTIVITY-004 E2: cut with an ellipsis, counted in characters, the advice to reapply stays. */
    @Test
    void uc004_e2_longTextIsTruncatedToTheColumn() {
        String reason = "\uD83D\uDCE6".repeat(1000);

        String body = render(NotificationEvents.rejected().with("The tax number is missing.", reason)).body();

        assertThat(body.codePointCount(0, body.length())).isEqualTo(NotificationTexts.MAX_BODY);
        assertThat(body).startsWith("You may apply again.").endsWith("\uD83D\uDCE6\u2026");
    }

    @Test
    void uc004_e2_aTextThatFitsExactlyIsNotTruncated() {
        String prefix = "You may apply again. Reason for the rejection: ";
        String reason = "x".repeat(NotificationTexts.MAX_BODY - prefix.length());

        String body = render(NotificationEvents.rejected().with("The tax number is missing.", reason)).body();

        assertThat(body).isEqualTo(prefix + reason);
    }

    /** Values are data: placeholders, dollar signs and backslashes in them are not interpreted. */
    @Test
    void valuesAreInsertedLiterally() {
        String body = render(NotificationEvents.approved().with("Acme Trading", "{reason} $1 \\\\ 'x'")).body();

        assertThat(body).isEqualTo("The seller application for {reason} $1 \\ 'x' was approved.");
    }

    /**
     * The task types (UC-ACTIVITY-005) are rendered in {@link TaskNotificationDraftTest}, the reminder
     * (UC-ACTIVITY-006) in {@link QuarantineReminderIntegrationTest}: no event turns into it.
     */
    @Test
    void everyTypeHasItsTexts() {
        assertThat(expected().map(a -> (NotificationType) a.get()[1]).distinct().toList())
                .containsExactlyInAnyOrderElementsOf(Stream.of(NotificationType.values())
                        .filter(type -> !type.getLinkResourceType().equals("TASK"))
                        .filter(type -> type != NotificationType.QUARANTINE_DECISION_REMINDER).toList());
    }
}
