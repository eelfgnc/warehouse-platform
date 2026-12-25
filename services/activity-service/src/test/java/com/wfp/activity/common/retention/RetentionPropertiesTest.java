package com.wfp.activity.common.retention;

import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;
import org.junit.jupiter.api.Test;

/** UC-ACTIVITY-008 BR-5: a configuration that would delete too much stops the start. */
class RetentionPropertiesTest {

    private static final Duration OK = Duration.ofDays(30);

    @Test
    void refusesPeriodsUnderOneDayAndAnEmptyBatch() {
        for (Duration wrong : new Duration[] {Duration.ZERO, Duration.ofDays(-90), Duration.ofSeconds(90)}) {
            assertThatIllegalArgumentException().isThrownBy(() -> new RetentionProperties(wrong, OK, OK, 1));
            assertThatIllegalArgumentException().isThrownBy(() -> new RetentionProperties(OK, wrong, OK, 1));
            assertThatIllegalArgumentException().isThrownBy(() -> new RetentionProperties(OK, OK, wrong, 1));
        }
        assertThatIllegalArgumentException().isThrownBy(() -> new RetentionProperties(OK, OK, OK, 0));
    }
}
