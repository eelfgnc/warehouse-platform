package com.wfp.inventory.lowstock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.wfp.inventory.stock.ProductStockLocked;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.MDC;

/** UC-INVENTORY-018: the alert rule and when it publishes. */
class LowStockDetectorTest {

    private static final Instant NOW = Instant.parse("2026-12-24T12:00:00Z");

    private final LowStockRepository repository = mock(LowStockRepository.class);
    private final LowStockEvents events = mock(LowStockEvents.class);
    private final LowStockDetector detector =
            new LowStockDetector(repository, events, Clock.fixed(NOW, ZoneOffset.UTC));

    private final UUID seller = UUID.randomUUID();
    private final UUID product = UUID.randomUUID();

    @AfterEach
    void clearContext() {
        MDC.clear();
    }

    /** BR-2 and UC-INVENTORY-004 E5: below is low, equal is not. */
    @ParameterizedTest
    @CsvSource({"4,5,LOW", "5,5,OK", "6,5,OK", "0,1,LOW", "1,1,OK"})
    void lowMeansBelowTheThreshold(int available, int threshold, AlertState expected) {
        assertThat(AlertState.of(available, threshold)).isEqualTo(expected);
    }

    /** BR-3. */
    @Test
    void publishesOnlyWhenTheStateChanges() {
        row(AlertState.LOW, 3);
        detector.evaluate(List.of(product));
        row(AlertState.OK, 5);
        detector.evaluate(List.of(product));

        verify(repository, never()).changeState(any(), any(), any());
        verifyNoInteractions(events);
    }

    @Test
    void publishesTheCrossing() {
        row(AlertState.OK, 4);
        detector.evaluate(List.of(product));
        verify(repository).changeState(product, AlertState.LOW, NOW);
        verify(events).detected(seller, product, "SKU-1", 4, 5, NOW);

        row(AlertState.LOW, 5);
        detector.evaluate(List.of(product));
        verify(repository).changeState(product, AlertState.OK, NOW);
        verify(events).resolved(seller, product, "SKU-1", 5, 5, NOW);
    }

    /** The trace of the time of the lock is used and the context at the commit is put back. */
    @Test
    void evaluatesInTheLoggingContextOfTheLock() {
        var seen = new AtomicReference<String>();
        doAnswer(call -> {
            seen.set(MDC.get("traceId"));
            return List.of();
        }).when(repository).lockForEvaluation(List.of(product));

        detector.onStockLocked(new ProductStockLocked(List.of(product), Map.of("traceId", "abc")));

        assertThat(seen.get()).isEqualTo("abc");
        assertThat(MDC.get("traceId")).isNull();
        MDC.put("traceId", "outer");
        detector.onStockLocked(new ProductStockLocked(List.of(product), Map.of()));
        assertThat(seen.get()).isNull();
        assertThat(MDC.get("traceId")).isEqualTo("outer");
    }

    private void row(AlertState state, int available) {
        when(repository.lockForEvaluation(List.of(product))).thenReturn(List.of(
                new LowStockRepository.Evaluation(product, seller, "SKU-1", 5, state, available)));
    }
}
