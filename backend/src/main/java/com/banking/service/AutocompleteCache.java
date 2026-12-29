package com.banking.service;

import com.banking.dto.AutocompleteSuggestion;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

@Component
public class AutocompleteCache {
    private static final Logger log = LoggerFactory.getLogger(AutocompleteCache.class);
    private static final TypeReference<List<AutocompleteSuggestion>> RESULTS = new TypeReference<>() {};
    private final StringRedisTemplate redis;
    private final MetricsService metrics;
    private final ObjectMapper json;
    private final Duration ttl;

    public AutocompleteCache(StringRedisTemplate redis, MetricsService metrics, ObjectMapper json,
                             @Value("${app.autocomplete.cache-ttl-seconds:300}") long ttlSeconds) {
        this.redis = redis;
        this.metrics = metrics;
        this.json = json;
        this.ttl = Duration.ofSeconds(ttlSeconds);
    }

    List<AutocompleteSuggestion> search(String scope, String query, int limit,
                                       Supplier<List<AutocompleteSuggestion>> load) {
        // Never cache a transaction's uncommitted view.
        // Account-number fragments typed into the transfer form stay out of Redis keys.
        if (!ttl.isPositive() || TransactionSynchronizationManager.isActualTransactionActive()
                || (scope.startsWith("bene:") && query.chars().anyMatch(Character::isDigit))) {
            return load.get();
        }

        String cacheKey = null;
        try {
            var values = redis.opsForValue();
            String versionKey = versionKey(scope);
            String version = values.get(versionKey);
            if (version == null) {
                String fresh = UUID.randomUUID().toString();
                version = Boolean.TRUE.equals(values.setIfAbsent(versionKey, fresh, ttl.multipliedBy(2)))
                        ? fresh : values.get(versionKey);
            }
            if (version != null) {
                cacheKey = "ac:v2:" + scope + ":" + version + ":" + limit + ":" + query;
                String cached = values.get(cacheKey);
                if (cached != null) {
                    List<AutocompleteSuggestion> results = json.readValue(cached, RESULTS);
                    metrics.recordCacheHit();
                    return results;
                }
            }
        } catch (RuntimeException | JsonProcessingException e) {
            log.debug("Autocomplete cache read unavailable", e);
        }

        metrics.recordCacheMiss();
        List<AutocompleteSuggestion> results = load.get();
        if (cacheKey != null) {
            try {
                redis.opsForValue().set(cacheKey, json.writeValueAsString(results), ttl);
            } catch (RuntimeException | JsonProcessingException e) {
                log.debug("Autocomplete cache write unavailable", e);
            }
        }
        return results;
    }

    void invalidateAfterCommit(String scope) {
        if (!ttl.isPositive()) return;
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            invalidate(scope);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                invalidate(scope);
            }
        });
    }

    private void invalidate(String scope) {
        try {
            // A racing read can only populate its old generation. Old results expire by TTL.
            redis.delete(versionKey(scope));
        } catch (RuntimeException e) {
            log.warn("Autocomplete invalidation unavailable. Cached results will expire by TTL.");
        }
    }

    private String versionKey(String scope) {
        return "ac:v2:" + scope + ":generation";
    }
}
