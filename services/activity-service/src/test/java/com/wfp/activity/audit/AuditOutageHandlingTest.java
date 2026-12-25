package com.wfp.activity.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** The log and the gauge of a paused consumer, and the limits of the back-off settings. */
@ExtendWith(OutputCaptureExtension.class)
class AuditOutageHandlingTest {

    private final Clock clock = mock(Clock.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final AuditOutageMonitor monitor = new AuditOutageMonitor(clock, meters);
    private final ConsumerRecord<String, String> record = new ConsumerRecord<>("audit.events", 0, 7, "key", "value");
    private final Exception unavailable = new IllegalStateException(new SQLException("secret value", "08006"));

    private void failAfter(Duration sinceStart) {
        when(clock.instant()).thenReturn(Instant.parse("2026-12-24T10:00:00Z").plus(sinceStart));
        monitor.failedDelivery(record, unavailable, 1);
    }

    private double gauge() {
        return meters.get(AuditOutageMonitor.GAUGE).gauge().value();
    }

    @Test
    void aLongOutageIsLoggedAtItsStartEveryFiveMinutesAndAtItsEnd(CapturedOutput output) {
        assertThat(gauge()).isZero();
        for (int seconds = 0; seconds <= 660; seconds += 30) {
            failAfter(Duration.ofSeconds(seconds));
        }
        assertThat(gauge()).isEqualTo(1);
        monitor.databaseReachable();
        monitor.databaseReachable();

        assertThat(gauge()).isZero();
        assertThat(output.getAll()).containsOnlyOnce("Database unavailable: audit.events is paused")
                .containsOnlyOnce("Database is back").doesNotContain("secret value");
        assertThat(output.getAll().split("Database still unavailable", -1)).hasSize(3);
    }

    @Test
    void otherFailuresAreLoggedPerAttemptAndAreNoOutage(CapturedOutput output) {
        monitor.failedDelivery(record, new IllegalStateException("secret value"), 2);

        assertThat(gauge()).isZero();
        assertThat(output.getAll()).contains("Attempt 2 to record audit event audit.events-0@7")
                .doesNotContain("secret value");
    }

    @Test
    void backOffHasDefaultsAndLimits() {
        var defaults = new AuditRetryProperties(null, null);

        assertThat(defaults.initialInterval()).isEqualTo(Duration.ofSeconds(1));
        assertThat(defaults.maxInterval()).isEqualTo(Duration.ofSeconds(30));
        assertThatThrownBy(() -> new AuditRetryProperties(Duration.ZERO, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AuditRetryProperties(Duration.ofSeconds(5), Duration.ofSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AuditRetryProperties(null, Duration.ofMinutes(6)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
