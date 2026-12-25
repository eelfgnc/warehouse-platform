package com.wfp.fulfillment.order;

import static org.assertj.core.api.Assertions.assertThat;

import com.wfp.fulfillment.support.AttachmentStub;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The races of packing (UC-FULFILLMENT-011). The stub holds the answer back, so that the requests are between their
 * first check and their write at the same time.
 */
class PackConcurrencyIntegrationTest extends PackTestBase {

    private final ExecutorService threads = Executors.newFixedThreadPool(2);

    @AfterEach
    void stopThreads() {
        threads.shutdownNow();
    }

    /** E5: both passed the first check; one stores, the other one is refused. */
    @Test
    void ofTwoWorkersOnePacksTheOrder() throws Exception {
        Ready order = picked();
        CountDownLatch asked = new CountDownLatch(2);
        CountDownLatch release = holdAnswers(asked);
        String other = staff(UUID.randomUUID(), "WAREHOUSE_WORKER", warehouseId);
        List<UUID> firstPhotos = photos(2);
        List<UUID> secondPhotos = photos(2);

        Future<Result> first = threads.submit(() -> pack(order.id(), parcel(firstPhotos)));
        Future<Result> second = threads.submit(() -> pack(other, order.id(), null, parcel(secondPhotos)));
        assertThat(asked.await(20, TimeUnit.SECONDS)).isTrue();
        release.countDown();
        List<Result> results = List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS));

        assertThat(results).extracting(Result::status).containsExactlyInAnyOrder(200, 409);
        assertThat(results).filteredOn(r -> r.status() == 409).singleElement()
                .satisfies(r -> assertProblem(r, 409, "CONCURRENT_MODIFICATION"));
        assertThat(storedPhotos(order.id())).containsExactlyElementsOf(
                results.getFirst().status() == 200 ? firstPhotos : secondPhotos);
        assertThat(published(order.id(), PACKED)).hasSize(1);
        assertThat(audited(order.id(), PACK_AUDIT)).hasSize(1);
    }

    /** E9: the same request sent again while the first one is still running. */
    @Test
    void aRepeatDuringTheFirstRequestIsRefused() throws Exception {
        Ready order = picked();
        CountDownLatch asked = new CountDownLatch(1);
        CountDownLatch release = holdAnswers(asked);
        List<UUID> photos = photos(1);
        String key = UUID.randomUUID().toString();

        Future<Result> first = threads.submit(() -> pack(worker, order.id(), key, parcel(photos)));
        assertThat(asked.await(20, TimeUnit.SECONDS)).isTrue();
        assertProblem(pack(worker, order.id(), key, parcel(photos)), 409, "IDEMPOTENCY_KEY_IN_PROGRESS");
        release.countDown();

        assertThat(first.get(30, TimeUnit.SECONDS).status()).isEqualTo(200);
        assertThat(published(order.id(), PACKED)).hasSize(1);
    }

    private static CountDownLatch holdAnswers(CountDownLatch asked) {
        CountDownLatch release = new CountDownLatch(1);
        AttachmentStub.answer(call -> {
            asked.countDown();
            try {
                release.await(1500, TimeUnit.MILLISECONDS); // below the read timeout, so a failing test ends
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return AttachmentStub.validExcept(call, Set.of());
        });
        return release;
    }
}
