package ru.posts.contests;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class PrizePoolTest {

    @Test
    void decrementsRemainingAndStopsAtZero() {
        List<Map<String, Object>> prizes = pool(2);
        assertThat(PrizePool.awardNext(prizes)).isPresent();
        assertThat(PrizePool.remainingTotal(prizes)).isEqualTo(1);
        assertThat(PrizePool.awardNext(prizes)).isPresent();
        assertThat(PrizePool.awardNext(prizes)).isEmpty();
        assertThat(PrizePool.remainingTotal(prizes)).isZero();
    }

    @Test
    void concurrentAwardsNeverExceedStock() throws Exception {
        List<Map<String, Object>> prizes = pool(5);
        Object lock = new Object();
        AtomicInteger awarded = new AtomicInteger();
        int threads = 20;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(executor.submit(() -> {
                try {
                    start.await();
                    synchronized (lock) {
                        if (PrizePool.awardNext(prizes).isPresent()) {
                            awarded.incrementAndGet();
                        }
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            }));
        }
        start.countDown();
        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        for (Future<?> future : futures) {
            future.get(5, TimeUnit.SECONDS);
        }
        executor.shutdownNow();
        assertThat(awarded.get()).isEqualTo(5);
        assertThat(PrizePool.remainingTotal(prizes)).isZero();
    }

    private static List<Map<String, Object>> pool(int remaining) {
        Map<String, Object> prize = new LinkedHashMap<>();
        prize.put("title", "Приз");
        prize.put("count", remaining);
        prize.put("remaining", remaining);
        List<Map<String, Object>> prizes = new ArrayList<>();
        prizes.add(prize);
        return prizes;
    }
}
