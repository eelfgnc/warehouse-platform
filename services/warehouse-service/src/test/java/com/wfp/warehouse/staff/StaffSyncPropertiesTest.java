package com.wfp.warehouse.staff;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** UC-WAREHOUSE-017 BR-2. */
class StaffSyncPropertiesTest {

    @Test
    void uc017_br2_theBackoffDoublesFrom10SecondsAndIsCappedAt15Minutes() {
        var properties = new StaffSyncProperties(20, 10, Duration.ofSeconds(10), Duration.ofMinutes(15),
                Duration.ofMinutes(2));
        assertThat(IntStream.rangeClosed(1, 9).mapToObj(properties::backoffAfter).map(Duration::toSeconds))
                .containsExactly(10L, 20L, 40L, 80L, 160L, 320L, 640L, 900L, 900L);
    }
}
