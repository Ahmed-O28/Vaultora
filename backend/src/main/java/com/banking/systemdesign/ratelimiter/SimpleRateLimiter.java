package com.banking.systemdesign.ratelimiter;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/** Per-process token buckets for development and Redis outages. */
public class SimpleRateLimiter implements RateLimiter {
    private record Bucket(int tokens, long lastRefill, long expiresAt) {}

    private final RateLimitProperties properties;
    private final LongSupplier clock;
    private final ConcurrentHashMap<String, Bucket> buckets = new ConcurrentHashMap<>();
    private final AtomicLong requests = new AtomicLong();

    public SimpleRateLimiter() {
        this(10, 60_000);
    }

    public SimpleRateLimiter(int capacity, long intervalMs) {
        this(new RateLimitProperties(capacity, capacity, intervalMs, Map.of()), System::currentTimeMillis);
    }

    SimpleRateLimiter(RateLimitProperties properties, LongSupplier clock) {
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    public Decision acquire(String category, String identity) {
        var policy = properties.forCategory(category);
        if (requests.incrementAndGet() % 256 == 0) {
            long now = clock.getAsLong();
            buckets.entrySet().removeIf(entry -> entry.getValue().expiresAt() <= now);
        }

        // Compute serializes updates only within a bucket. Publish an immutable snapshot for cleanup.
        Decision[] decision = new Decision[1];
        buckets.compute(category + ":" + identity, (key, old) -> {
            long now = clock.getAsLong();
            if (old == null || now >= old.expiresAt()) {
                old = new Bucket(policy.capacity(), now, now + policy.ttlMs());
            }
            long elapsed = Math.max(0, now - old.lastRefill());
            long intervals = elapsed / policy.refillIntervalMs();
            long last = old.lastRefill() + intervals * policy.refillIntervalMs();
            int tokens = (int) Math.min(policy.capacity(), old.tokens() + intervals * policy.refillRate());
            decision[0] = new Decision(tokens > 0 ? 0 : policy.refillIntervalMs() - elapsed % policy.refillIntervalMs());
            return new Bucket(Math.max(0, tokens - 1), last, now + policy.ttlMs());
        });
        return decision[0];
    }

    @Override
    public void reset(String category, String identity) {
        buckets.remove(category + ":" + identity);
    }
}
