package com.example.ratelimiter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class SlidingWindowRateLimiterTest {
    private static final Duration WINDOW = Duration.ofSeconds(10);

    @Test
    void acceptsARequestAsSoonAsTheOldestTimestampExpires() {
        AtomicLong now = new AtomicLong();
        SlidingWindowRateLimiter limiter = new SlidingWindowRateLimiter(3, WINDOW, now::get);

        assertTrue(limiter.tryAcquire("alice"));
        now.set(TimeUnit.SECONDS.toNanos(2));
        assertTrue(limiter.tryAcquire("alice"));
        now.set(TimeUnit.SECONDS.toNanos(4));
        assertTrue(limiter.tryAcquire("alice"));

        now.set(WINDOW.toNanos() - 1);
        assertFalse(limiter.tryAcquire("alice"));
        now.set(WINDOW.toNanos());
        assertTrue(limiter.tryAcquire("alice"));
        assertFalse(limiter.tryAcquire("alice"));
    }

    @Test
    void rejectedRequestsDoNotExtendTheWindow() {
        AtomicLong now = new AtomicLong();
        SlidingWindowRateLimiter limiter = new SlidingWindowRateLimiter(1, WINDOW, now::get);

        assertTrue(limiter.tryAcquire("alice"));
        now.set(TimeUnit.SECONDS.toNanos(3));
        assertFalse(limiter.tryAcquire("alice"));
        now.set(TimeUnit.SECONDS.toNanos(9));
        assertFalse(limiter.tryAcquire("alice"));
        now.set(WINDOW.toNanos());
        assertTrue(limiter.tryAcquire("alice"));
    }

    @Test
    void clientsHaveIndependentQuotas() {
        SlidingWindowRateLimiter limiter = new SlidingWindowRateLimiter(1, WINDOW, () -> 0L);

        assertTrue(limiter.tryAcquire("alice"));
        assertFalse(limiter.tryAcquire("alice"));
        assertTrue(limiter.tryAcquire("bob"));
        assertFalse(limiter.tryAcquire("bob"));
    }

    @Test
    void inspectionShowsActiveAcceptedRequestsInQueueOrder() {
        long firstTimestamp = TimeUnit.SECONDS.toNanos(1);
        long secondTimestamp = TimeUnit.SECONDS.toNanos(3);
        AtomicLong now = new AtomicLong(firstTimestamp);
        SlidingWindowRateLimiter limiter = new SlidingWindowRateLimiter(2, WINDOW, now::get);

        assertTrue(limiter.tryAcquire("alice"));
        now.set(secondTimestamp);
        assertTrue(limiter.tryAcquire("alice"));
        now.set(TimeUnit.SECONDS.toNanos(4));
        assertFalse(limiter.tryAcquire("alice"));

        now.set(TimeUnit.SECONDS.toNanos(5));
        var snapshot = limiter.inspect("alice");
        assertEquals(2, snapshot.recordedCount());
        assertEquals(0, snapshot.remaining());
        assertEquals(List.of(firstTimestamp, secondTimestamp),
                snapshot.requests().stream().map(request -> request.timestampNanos()).toList());
        assertEquals(4_000L, snapshot.requests().get(0).ageMs());
        assertEquals(6_000L, snapshot.requests().get(0).expiresInMs());

        now.set(firstTimestamp + WINDOW.toNanos());
        var atExpiry = limiter.inspect("alice");
        assertEquals(1, atExpiry.recordedCount());
        assertEquals(1, atExpiry.remaining());
        assertEquals(secondTimestamp, atExpiry.requests().get(0).timestampNanos());
        assertTrue(limiter.tryAcquire("alice"));
        assertEquals(List.of(firstTimestamp, secondTimestamp),
                snapshot.requests().stream().map(request -> request.timestampNanos()).toList());
    }

    @Test
    void inspectionReturnsAnEmptyWindowForANewClientAndUsesNoQuota() {
        AtomicLong now = new AtomicLong();
        SlidingWindowRateLimiter limiter = new SlidingWindowRateLimiter(2, WINDOW, now::get);

        var empty = limiter.inspect("bob");
        assertEquals("bob", empty.clientId());
        assertEquals(2, empty.limit());
        assertEquals(10_000L, empty.windowMs());
        assertEquals(0, empty.recordedCount());
        assertEquals(2, empty.remaining());
        assertTrue(empty.requests().isEmpty());

        assertTrue(limiter.tryAcquire("bob"));
        var oneRecorded = limiter.inspect("bob");
        assertEquals(1, oneRecorded.recordedCount());
        assertEquals(oneRecorded, limiter.inspect("bob"));
        assertTrue(limiter.tryAcquire("bob"));
        assertEquals(2, limiter.inspect("bob").recordedCount());
    }

    @Test
    void concurrentRequestsFromOneClientShareTheSameQuota() throws Exception {
        int requestCount = 8;
        int limit = 3;
        SlidingWindowRateLimiter limiter = new SlidingWindowRateLimiter(limit, WINDOW, () -> 0L);
        ExecutorService callers = Executors.newFixedThreadPool(requestCount);
        CountDownLatch ready = new CountDownLatch(requestCount);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> decisions = new ArrayList<>();

        try {
            for (int i = 0; i < requestCount; i++) {
                decisions.add(callers.submit(() -> {
                    ready.countDown();
                    start.await();
                    return limiter.tryAcquire("alice");
                }));
            }

            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            int allowed = 0;
            for (Future<Boolean> decision : decisions) {
                if (decision.get(5, TimeUnit.SECONDS)) {
                    allowed++;
                }
            }
            assertEquals(limit, allowed);
        } finally {
            callers.shutdownNow();
        }
    }
}
