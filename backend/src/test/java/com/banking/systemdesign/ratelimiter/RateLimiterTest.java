package com.banking.systemdesign.ratelimiter;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class RateLimiterTest {
    private final AtomicLong clock = new AtomicLong();
    private final RateLimitProperties config = new RateLimitProperties(2, 1, 2500,
            Map.of("autocomplete", new RateLimitProperties.Policy(3, 2, 1000)));
    private final SimpleRateLimiter local = new SimpleRateLimiter(config, clock::get);

    @Test
    void retryUsesNextBoundaryAndRejectedRequestsDoNotDelayRefill() {
        assertThat(local.allowRequest("a")).isTrue();
        assertThat(local.allowRequest("a")).isTrue();
        assertThat(local.acquire("default", "a").retryAfterSeconds()).isEqualTo(3);
        clock.set(1501);
        assertThat(local.acquire("default", "a").retryAfterMs()).isEqualTo(999);
        clock.set(2500);
        assertThat(local.allowRequest("a")).isTrue();
        assertThat(local.allowRequest("a")).isFalse();
        clock.set(30_000);
        assertThat(local.allowRequest("a")).isTrue();
        assertThat(local.allowRequest("a")).isTrue();
        assertThat(local.allowRequest("a")).isFalse();
    }

    @Test
    void overridesDoNotShareTokensAcrossActionsOrUsers() {
        for (int i = 0; i < 3; i++) assertThat(local.acquire("autocomplete", "a").allowed()).isTrue();
        assertThat(local.acquire("autocomplete", "a").allowed()).isFalse();
        assertThat(local.acquire("autocomplete", "b").allowed()).isTrue();
        assertThat(local.acquire("transfer", "a").allowed()).isTrue();
        clock.set(1000);
        assertThat(local.acquire("autocomplete", "a").allowed()).isTrue();
        assertThat(local.acquire("autocomplete", "a").allowed()).isTrue();
        assertThat(local.acquire("autocomplete", "a").allowed()).isFalse();
        local.reset("autocomplete", "a");
        assertThat(local.acquire("autocomplete", "a").allowed()).isTrue();
    }

    @Test
    void simultaneousRequestsConsumeEachTokenOnlyOnce() throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(8)) {
            List<Future<Boolean>> calls = IntStream.range(0, 100).mapToObj(i ->
                    pool.submit(() -> {
                        start.await();
                        return local.allowRequest("one-customer");
                    })).toList();
            start.countDown();
            int allowed = 0;
            for (var call : calls) if (call.get()) allowed++;
            assertThat(allowed).isEqualTo(2);
        }
    }

    @Test
    void redisOutageUsesTheConfiguredQuotaAndCountsFallbackDecisions() {
        var redis = mock(StringRedisTemplate.class, invocation -> {
            throw new RedisConnectionFailureException("offline");
        });
        var limiter = new RedisTokenBucketRateLimiter(redis, config);
        for (int i = 0; i < 3; i++) assertThat(limiter.acquire("autocomplete", "a").allowed()).isTrue();
        assertThat(limiter.acquire("autocomplete", "a").allowed()).isFalse();
        assertThat(limiter.getFallbackCount()).isEqualTo(4);
        assertThat(limiter.getAllowedCount()).isEqualTo(3);
        assertThat(limiter.getRejectedCount()).isEqualTo(1);
    }

    @Test
    void invalidPoliciesFailAtConfigurationTime() {
        assertThatThrownBy(() -> new RateLimitProperties.Policy(1, 0, 1000))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
