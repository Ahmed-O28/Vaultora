package com.banking.systemdesign.ratelimiter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.LongAdder;

@Component
@EnableConfigurationProperties(RateLimitProperties.class)
public class RedisTokenBucketRateLimiter implements RateLimiter {
    private static final Logger log = LoggerFactory.getLogger(RedisTokenBucketRateLimiter.class);

    // Use the Redis clock so clients on different machines agree on the next refill.
    // Read, refill, consume and return the remaining wait in a single atomic operation.
    private static final DefaultRedisScript<Long> SCRIPT = new DefaultRedisScript<>("""
            local capacity = tonumber(ARGV[1])
            local rate = tonumber(ARGV[2])
            local interval = tonumber(ARGV[3])
            local time = redis.call('TIME')
            local now = tonumber(time[1]) * 1000 + math.floor(tonumber(time[2]) / 1000)
            local bucket = redis.call('HMGET', KEYS[1], 'tokens', 'lastRefill')
            local tokens = math.min(capacity, tonumber(bucket[1]) or capacity)
            local last = tonumber(bucket[2]) or now
            local elapsed = math.max(0, now - last)
            local steps = math.floor(elapsed / interval)
            tokens = math.min(capacity, tokens + steps * rate)
            last = last + steps * interval
            local wait = 0
            if tokens > 0 then
                tokens = tokens - 1
            else
                wait = interval - (elapsed % interval)
            end
            redis.call('HSET', KEYS[1], 'tokens', tokens, 'lastRefill', last)
            redis.call('PEXPIRE', KEYS[1], ARGV[4])
            return wait
            """, Long.class);

    private final StringRedisTemplate redis;
    private final RateLimitProperties properties;
    private final SimpleRateLimiter fallback;
    private final AtomicBoolean degraded = new AtomicBoolean();
    private final LongAdder allowed = new LongAdder();
    private final LongAdder rejected = new LongAdder();
    private final LongAdder fallbackDecisions = new LongAdder();
    private final LongAdder nanos = new LongAdder();

    public RedisTokenBucketRateLimiter(StringRedisTemplate redis, RateLimitProperties properties) {
        this.redis = redis;
        this.properties = properties;
        this.fallback = new SimpleRateLimiter(properties, System::currentTimeMillis);
    }

    @Override
    public Decision acquire(String category, String identity) {
        long start = System.nanoTime();
        var policy = properties.forCategory(category);
        Decision decision;
        try {
            Long wait = redis.execute(SCRIPT, List.of(redisKey(category, identity)),
                    String.valueOf(policy.capacity()), String.valueOf(policy.refillRate()),
                    String.valueOf(policy.refillIntervalMs()), String.valueOf(policy.ttlMs()));
            if (wait == null || wait < 0) {
                throw new IllegalStateException("Missing token bucket decision");
            }
            decision = new Decision(wait);
            if (degraded.getAndSet(false)) {
                log.info("Redis rate limiting restored");
            }
        } catch (RuntimeException e) {
            if (!degraded.getAndSet(true)) {
                log.warn("Redis rate limiting unavailable, using per-instance buckets: {}", e.getMessage());
            }
            fallbackDecisions.increment();
            decision = fallback.acquire(category, identity);
        }
        (decision.allowed() ? allowed : rejected).increment();
        nanos.add(System.nanoTime() - start);
        return decision;
    }

    private String redisKey(String category, String identity) {
        return "rl:" + category + ":" + identity;
    }

    @Override
    public void reset(String category, String identity) {
        try {
            redis.delete(redisKey(category, identity));
        } catch (RuntimeException e) {
            log.warn("Could not reset the Redis bucket: {}", e.getMessage());
        }
        fallback.reset(category, identity);
    }

    public long getAllowedCount() { return allowed.sum(); }
    public long getRejectedCount() { return rejected.sum(); }
    public long getDecisionCount() { return allowed.sum() + rejected.sum(); }
    public long getFallbackCount() { return fallbackDecisions.sum(); }
    public int getCapacity() { return properties.capacity(); }
    public int getRefillRate() { return properties.refillRate(); }
    public long getRefillIntervalMs() { return properties.refillIntervalMs(); }

    public double getAverageDecisionLatencyMs() {
        long count = getDecisionCount();
        return count == 0 ? 0 : nanos.sum() / (double) count / 1_000_000.0;
    }
}
