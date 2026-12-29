package com.banking;

import com.banking.dto.BeneficiaryRequest;
import com.banking.repository.CustomerRepository;
import com.banking.service.BankingAutocompleteService;
import com.banking.service.CustomerService;
import com.banking.service.BillerService;
import com.banking.service.MetricsService;
import com.banking.systemdesign.ratelimiter.RateLimitProperties;
import com.banking.systemdesign.ratelimiter.RedisTokenBucketRateLimiter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Opt in with -Dtest=RedisIntegrationIT against a disposable Redis instance. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:redis_it;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "ratelimiter.policies.autocomplete.capacity=3",
        "ratelimiter.policies.autocomplete.refill-rate=1",
        "ratelimiter.policies.autocomplete.refill-interval-ms=60000"
})
class RedisIntegrationIT {
    @Autowired StringRedisTemplate redis;
    @Autowired RedisTokenBucketRateLimiter first;
    @Autowired RateLimitProperties properties;
    @Autowired BankingAutocompleteService search;
    @Autowired BillerService billers;
    @Autowired CustomerService customerService;
    @Autowired CustomerRepository customers;
    @Autowired MetricsService metrics;

    @Test
    void twoInstancesShareOneAtomicBucketWithAnExpiry() {
        String id = "it-" + UUID.randomUUID();
        var second = new RedisTokenBucketRateLimiter(redis, properties);
        try {
            assertThat(first.acquire("autocomplete", id).allowed()).isTrue();
            assertThat(second.acquire("autocomplete", id).allowed()).isTrue();
            assertThat(first.acquire("autocomplete", id).allowed()).isTrue();
            assertThat(second.acquire("autocomplete", id).retryAfterSeconds()).isBetween(1L, 60L);
            assertThat(first.acquire("transfer", id).allowed()).isTrue();
            assertThat(first.getFallbackCount() + second.getFallbackCount()).isZero();
            assertThat(redis.getExpire("rl:autocomplete:" + id)).isPositive();
            // Move the bucket back by one full interval without sleeping.
            redis.opsForHash().increment("rl:autocomplete:" + id, "lastRefill", -60000L);
            assertThat(first.acquire("autocomplete", id).allowed()).isTrue();
            assertThat(second.acquire("autocomplete", id).allowed()).isFalse();
        } finally {
            first.reset("autocomplete", id);
            first.reset("transfer", id);
        }
    }

    @Test
    void addingAPayeeOnlyInvalidatesTheOwnersSuggestions() {
        var alice = customers.findByEmail("alice@bank.local").orElseThrow().getCustomerId();
        var bob = customers.findByEmail("bob@bank.local").orElseThrow().getCustomerId();
        assertThat(search.suggestBeneficiaries(alice, "demo", 5)).isEmpty();
        assertThat(search.suggestBeneficiaries(bob, "demo", 5)).isEmpty();
        customerService.addBeneficiary(alice, new BeneficiaryRequest("ACC-2002", "Demo payee"));
        assertThat(search.suggestBeneficiaries(alice, "demo", 5)).hasSize(1);
        long hits = (long) metrics.getMetricsSnapshot().get("cacheHits");
        assertThat(search.suggestBeneficiaries(bob, "demo", 5)).isEmpty();
        assertThat(metrics.getMetricsSnapshot().get("cacheHits")).isEqualTo(hits + 1);
    }

    @Test
    void cachedResultsChangeAfterBothStatusTransitions() {
        try {
            billers.updateBillerStatus("TAX-001", "ACTIVE");
            assertThat(search.suggestBillers("tax", 5)).hasSize(1);
            long hits = (long) metrics.getMetricsSnapshot().get("cacheHits");
            assertThat(search.suggestBillers(" TAX ", 5)).hasSize(1);
            assertThat(metrics.getMetricsSnapshot().get("cacheHits")).isEqualTo(hits + 1);
            billers.updateBillerStatus("TAX-001", "INACTIVE");
            assertThat(search.suggestBillers("tax", 5)).isEmpty();
        } finally {
            billers.updateBillerStatus("TAX-001", "ACTIVE");
        }
        assertThat(search.suggestBillers("tax", 5)).hasSize(1);
    }
}
