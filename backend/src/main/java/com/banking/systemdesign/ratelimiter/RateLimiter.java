package com.banking.systemdesign.ratelimiter;

public interface RateLimiter {
    /** Zero means the request consumed one token. Otherwise wait until the next refill. */
    record Decision(long retryAfterMs) {
        public boolean allowed() {
            return retryAfterMs == 0;
        }

        public long retryAfterSeconds() {
            return Math.ceilDiv(retryAfterMs, 1000L);
        }
    }

    Decision acquire(String category, String identity);

    default boolean allowRequest(String key) {
        return acquire("default", key).allowed();
    }

    void reset(String category, String identity);

    default void reset(String key) {
        reset("default", key);
    }
}
