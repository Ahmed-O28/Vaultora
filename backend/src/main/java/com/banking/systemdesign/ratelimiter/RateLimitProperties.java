package com.banking.systemdesign.ratelimiter;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.Map;

@ConfigurationProperties("ratelimiter")
public record RateLimitProperties(@DefaultValue("10") int capacity,
                                  @DefaultValue("20") int refillRate,
                                  @DefaultValue("15000") long refillIntervalMs,
                                  Map<String, Policy> policies) {
    public RateLimitProperties {
        validate(capacity, refillRate, refillIntervalMs);
        policies = policies == null ? Map.of() : Map.copyOf(policies);
    }

    public Policy forCategory(String category) {
        Policy override = policies.get(category);
        return override != null ? override : new Policy(capacity, refillRate, refillIntervalMs);
    }

    public record Policy(int capacity, int refillRate, long refillIntervalMs) {
        public Policy {
            validate(capacity, refillRate, refillIntervalMs);
        }

        // Retain the bucket until even an empty balance would be full again.
        long ttlMs() {
            return Math.multiplyExact(Math.ceilDiv((long) capacity, refillRate) + 1, refillIntervalMs);
        }
    }

    private static void validate(int capacity, int refillRate, long interval) {
        if (capacity <= 0 || refillRate <= 0 || interval <= 0) {
            throw new IllegalArgumentException("Rate limit capacity, refill rate and interval must be positive");
        }
    }
}
