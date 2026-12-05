package com.example.ratelimiter;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

public final class SlidingWindowRateLimiter {
    private final int limit;
    private final long windowNanos;
    private final LongSupplier nanoTime;
    private final ConcurrentHashMap<String, ArrayDeque<Long>> requestsByClient = new ConcurrentHashMap<>();

    public SlidingWindowRateLimiter(int limit, Duration window, LongSupplier nanoTime) {
        if (limit < 1 || window.isZero() || window.isNegative()) {
            throw new IllegalArgumentException("The limit and window must be positive");
        }
        this.limit = limit;
        this.windowNanos = window.toNanos();
        this.nanoTime = Objects.requireNonNull(nanoTime);
    }

    public boolean tryAcquire(String clientId) {
        ArrayDeque<Long> requests = requestsByClient.computeIfAbsent(clientId, key -> new ArrayDeque<>());

        // Keep cleanup, the quota check, and recording together for this client.
        synchronized (requests) {
            long now = nanoTime.getAsLong();
            while (!requests.isEmpty() && now - requests.peekFirst() >= windowNanos) {
                requests.removeFirst();
            }

            if (requests.size() >= limit) {
                return false;
            }
            requests.addLast(now);
            return true;
        }
    }

    public WindowSnapshot inspect(String clientId) {
        List<RecordedRequest> active = activeRequests(requestsByClient.get(clientId));
        return new WindowSnapshot(clientId, limit, TimeUnit.NANOSECONDS.toMillis(windowNanos),
                active.size(), limit - active.size(), active);
    }

    private List<RecordedRequest> activeRequests(ArrayDeque<Long> requests) {
        if (requests == null) {
            return List.of();
        }

        synchronized (requests) {
            long now = nanoTime.getAsLong();
            List<RecordedRequest> active = new ArrayList<>();
            for (long timestamp : requests) {
                long ageNanos = now - timestamp;
                if (ageNanos < windowNanos) {
                    active.add(new RecordedRequest(timestamp, TimeUnit.NANOSECONDS.toMillis(ageNanos),
                            TimeUnit.NANOSECONDS.toMillis(windowNanos - ageNanos)));
                }
            }
            return List.copyOf(active);
        }
    }

    public record WindowSnapshot(String clientId, int limit, long windowMs, int recordedCount, int remaining,
                                 List<RecordedRequest> requests) {
    }

    public record RecordedRequest(long timestampNanos, long ageMs, long expiresInMs) {
    }
}
