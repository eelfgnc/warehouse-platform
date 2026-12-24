package com.wfp.inventory.common.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.wfp.inventory.common.outbox.OutboundEvent;
import com.wfp.inventory.common.outbox.OutboxPublisher;
import com.wfp.inventory.common.security.CurrentUserProvider;
import com.wfp.inventory.common.web.CorrelationContext;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

class AuditEventPublisherTest {

    private final OutboxPublisher outbox = mock(OutboxPublisher.class);
    @SuppressWarnings("unchecked")
    private final CorrelationContext correlation = new CorrelationContext(mock(ObjectProvider.class));
    private final AuditEventPublisher audit = new AuditEventPublisher(outbox, new CurrentUserProvider(), correlation,
            Clock.fixed(Instant.parse("2026-10-07T14:03:22.123456Z"), ZoneOffset.UTC));

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> publishedData() {
        var captor = ArgumentCaptor.forClass(OutboundEvent.class);
        verify(outbox).publish(captor.capture());
        OutboundEvent event = captor.getValue();
        assertThat(event.topic()).isEqualTo("audit.events");
        assertThat(event.type()).isEqualTo("audit.AuditRecorded.v1");
        return (Map<String, Object>) event.data();
    }

    @Test
    void recordsTheAuthenticatedActorAndRoles() {
        UUID userId = UUID.randomUUID();
        UUID adjustmentId = UUID.randomUUID();
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").claim("seller_id", UUID.randomUUID().toString()).subject(userId.toString())
                .claim("roles", List.of("SELLER", "ADMIN", "offline_access", "default-roles-warehouse")).build();
        SecurityContextHolder.getContext().setAuthentication(
                new com.wfp.inventory.common.security.JwtAuthConverter().convert(jwt));

        audit.record("STOCK_ADJUSTED", "STOCK_ADJUSTMENT", adjustmentId, null, Map.of("reason", "LOST"));

        Map<String, Object> data = publishedData();
        assertThat(data).containsEntry("actorId", userId.toString())
                .containsEntry("actorRoles", List.of("ADMIN", "SELLER"))
                .containsEntry("action", "STOCK_ADJUSTED")
                .containsEntry("resourceId", adjustmentId.toString())
                .containsEntry("occurredAt", "2026-10-07T14:03:22.123Z")
                .containsEntry("details", Map.of("reason", "LOST"))
                .doesNotContainKey("sellerId");
    }

    @Test
    void systemActorUsesTheServiceNameAndSystemRole() {
        audit.recordAsSystem("RESERVATION_RELEASED", "STOCK_ADJUSTMENT", UUID.randomUUID(), UUID.randomUUID(), null);

        assertThat(publishedData()).containsEntry("actorId", "system:inventory-service")
                .containsEntry("actorRoles", List.of("SYSTEM")).containsEntry("details", Map.of());
    }

    @Test
    void recordWithoutAuthenticatedUser_isRejected() {
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> audit.record("X", "STOCK_ADJUSTMENT", UUID.randomUUID(), null, null))
                .isInstanceOf(org.springframework.security.core.AuthenticationException.class);
    }
}
