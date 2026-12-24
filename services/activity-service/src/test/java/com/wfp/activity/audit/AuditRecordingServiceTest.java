package com.wfp.activity.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.wfp.activity.audit.dto.AuditRecorded;
import com.wfp.activity.common.inbox.IncomingEvent;
import com.wfp.activity.common.inbox.NonRetryableEventException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Business rules of UC-ACTIVITY-001 without a database. */
class AuditRecordingServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-24T10:00:00Z");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final AuditEntryRepository entries = mock(AuditEntryRepository.class);
    private final AuditRecordingService service =
            new AuditRecordingService(entries, Clock.fixed(NOW, ZoneOffset.UTC));

    private static IncomingEvent event(String source) {
        return new IncomingEvent(UUID.randomUUID(), "audit.AuditRecorded.v1", source, null, null, null, null);
    }

    /** A valid payload with some fields replaced; a null value removes the field. */
    private static AuditRecorded data(Map<String, Object> changes) {
        var fields = new java.util.HashMap<String, Object>(Map.of("actorId", "system:inventory-service",
                "actorRoles", List.of("SYSTEM"), "action", "STOCK_RESERVED", "resourceType", "FULFILLMENT_ORDER",
                "resourceId", "r-1", "occurredAt", "2026-12-24T09:59:59.123Z"));
        fields.putAll(changes);
        fields.values().removeIf(java.util.Objects::isNull);
        return JSON.convertValue(fields, AuditRecorded.class);
    }

    private static Map<String, Object> with(String field, Object value) {
        var map = new java.util.HashMap<String, Object>();
        map.put(field, value);
        return map;
    }

    private NewAuditEntry recorded(AuditRecorded data) {
        when(entries.insertIfAbsent(any())).thenReturn(true);
        service.record(event("/inventory-service"), data);
        var captor = ArgumentCaptor.forClass(NewAuditEntry.class);
        verify(entries).insertIfAbsent(captor.capture());
        return captor.getValue();
    }

    /** UC-ACTIVITY-001 main flow and A2. */
    @Test
    void mapsAllFields_systemActorUnchanged() {
        NewAuditEntry entry = recorded(data(Map.of()));

        assertThat(entry.id().version()).isEqualTo(7);
        assertThat(entry.actorId()).isEqualTo("system:inventory-service");
        assertThat(entry.actorRoles()).containsExactly("SYSTEM");
        assertThat(entry.eventSource()).isEqualTo("/inventory-service");
        assertThat(entry.occurredAt()).isEqualTo(Instant.parse("2026-12-24T09:59:59.123Z"));
        assertThat(entry.recordedAt()).isEqualTo(NOW);
        assertThat(entry.details()).isEqualTo("{}");
        assertThat(entry.sellerId()).isNull();
        assertThat(entry.warehouseId()).isNull();
        assertThat(entry.traceId()).isNull();
    }

    /** UC-ACTIVITY-001 A4 and A3. */
    @Test
    void emptyRolesAndUnknownValuesAreAccepted() {
        NewAuditEntry entry = recorded(data(Map.of("actorRoles", List.of(), "action", "SOMETHING_NEW_2",
                "resourceType", "HOLOGRAM")));

        assertThat(entry.actorRoles()).isEmpty();
        assertThat(entry.action()).isEqualTo("SOMETHING_NEW_2");
        assertThat(entry.resourceType()).isEqualTo("HOLOGRAM");
    }

    /** Details at exactly 16 KB (UTF-8 bytes) are kept, one byte more is replaced. */
    @Test
    void detailsOverSixteenKilobytesAreReplaced() {
        // {"v":"..."} is 8 bytes around the value; the euro sign is 3 bytes
        String atLimit = "€".repeat(5000) + "x".repeat(16 * 1024 - 8 - 15000);

        assertThat(recorded(data(Map.of("details", Map.of("v", atLimit)))).details())
                .isEqualTo("{\"v\":\"" + atLimit + "\"}");
        org.mockito.Mockito.clearInvocations(entries);
        assertThat(recorded(data(Map.of("details", Map.of("v", atLimit + "x")))).details())
                .isEqualTo("{\"truncated\": true}");
    }

    @Test
    void nullValuesInsideDetailsAreKept() {
        JsonNode details = JSON.readTree("{\"old\":null,\"new\":\"A\"}");

        assertThat(recorded(data(Map.of("details", details))).details()).isEqualTo("{\"old\":null,\"new\":\"A\"}");
    }

    @ParameterizedTest
    @ValueSource(strings = {"too long", "nul"})
    void unusableTraceIdIsDroppedButTheEntryIsKept(String kind) {
        String traceId = kind.equals("nul") ? "a\0b" : "f".repeat(65);

        assertThat(recorded(data(Map.of("traceId", traceId))).traceId()).isNull();
    }

    @Test
    void traceIdOfColumnLengthIsKept() {
        assertThat(recorded(data(Map.of("traceId", "f".repeat(64)))).traceId()).hasSize(64);
    }

    static Stream<Map<String, Object>> invalidPayloads() {
        return Stream.of(
                with("actorId", null), with("actorId", " "), with("actorRoles", null),
                with("actorRoles", Arrays.asList("ADMIN", null)), with("action", null), with("action", "stockReserved"),
                with("action", "STOCK-RESERVED"), with("resourceType", null), with("resourceType", "fulfillment"),
                with("resourceId", null), with("resourceId", "x".repeat(101)), with("action", "A".repeat(101)),
                with("occurredAt", null), with("occurredAt", "yesterday"), with("occurredAt", "+20000-01-01T00:00:00Z"),
                with("actorId", "a\0b"), with("actorRoles", List.of("a\0")),
                with("details", List.of("x")), with("details", "text"), with("details", Map.of("k", "a\0")),
                with("details", Map.of("a\0", 1)), with("details", Map.of("k", List.of(Map.of("n", "\0")))));
    }

    /** UC-ACTIVITY-001 E1: nothing is stored and the event is not retried. */
    @ParameterizedTest
    @MethodSource("invalidPayloads")
    void invalidPayloadIsNonRetryable(Map<String, Object> change) {
        AuditRecorded data = data(change);

        assertThatThrownBy(() -> service.record(event("/inventory-service"), data))
                .isInstanceOf(NonRetryableEventException.class);
        verifyNoInteractions(entries);
    }

    @Test
    void envelopeWithoutSourceIsNonRetryable() {
        assertThatThrownBy(() -> service.record(event(null), data(Map.of())))
                .isInstanceOf(NonRetryableEventException.class);
        verifyNoInteractions(entries);
    }
}
