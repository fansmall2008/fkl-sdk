package com.fkl.sdk;

/**
 * Retry policy for transient failures: HTTP 429 (RATE_LIMITED), HTTP 5xx and network I/O errors.
 * <p>
 * Backoff is exponential ({@code baseDelayMillis * 2^(attempt-1)}, capped at {@code maxDelayMillis}).
 * When the server sends a {@code Retry-After} header (delta-seconds), it takes precedence.
 * {@code POST /register} is never retried because registration is not idempotent.
 */
public final class RetryPolicy {

    private final int maxAttempts;
    private final long baseDelayMillis;
    private final long maxDelayMillis;
    private final boolean respectRetryAfter;

    private RetryPolicy(Builder builder) {
        this.maxAttempts = builder.maxAttempts;
        this.baseDelayMillis = builder.baseDelayMillis;
        this.maxDelayMillis = builder.maxDelayMillis;
        this.respectRetryAfter = builder.respectRetryAfter;
    }

    /** 3 attempts, 500 ms base delay, 8 s max delay, honours Retry-After. */
    public static RetryPolicy defaults() {
        return builder().build();
    }

    /** Never retry (single attempt). */
    public static RetryPolicy none() {
        return builder().maxAttempts(1).build();
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Total number of attempts including the first one. */
    public int maxAttempts() {
        return maxAttempts;
    }

    /** Whether an HTTP status code is considered transient and worth retrying. */
    public boolean isRetryableStatus(int statusCode) {
        return statusCode == 429 || (statusCode >= 500 && statusCode <= 599);
    }

    /**
     * Delay before the next attempt.
     *
     * @param failedAttempt 1-based number of the attempt that just failed
     * @param retryAfterHeader raw {@code Retry-After} response header value, or {@code null}
     * @return delay in milliseconds
     */
    public long delayMillis(int failedAttempt, String retryAfterHeader) {
        if (respectRetryAfter && retryAfterHeader != null) {
            Long seconds = parseRetryAfterSeconds(retryAfterHeader);
            if (seconds != null) {
                return seconds * 1000L;
            }
        }
        int shift = Math.min(Math.max(0, failedAttempt - 1), 30);
        long delay = baseDelayMillis << shift;
        return Math.min(delay, maxDelayMillis);
    }

    private static Long parseRetryAfterSeconds(String header) {
        try {
            long seconds = Long.parseLong(header.trim());
            return seconds >= 0 ? seconds : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static final class Builder {
        private int maxAttempts = 3;
        private long baseDelayMillis = 500L;
        private long maxDelayMillis = 8_000L;
        private boolean respectRetryAfter = true;

        private Builder() {
        }

        public Builder maxAttempts(int maxAttempts) {
            if (maxAttempts < 1) {
                throw new IllegalArgumentException("maxAttempts must be >= 1");
            }
            this.maxAttempts = maxAttempts;
            return this;
        }

        public Builder baseDelayMillis(long baseDelayMillis) {
            if (baseDelayMillis < 0) {
                throw new IllegalArgumentException("baseDelayMillis must be >= 0");
            }
            this.baseDelayMillis = baseDelayMillis;
            return this;
        }

        public Builder maxDelayMillis(long maxDelayMillis) {
            if (maxDelayMillis < 0) {
                throw new IllegalArgumentException("maxDelayMillis must be >= 0");
            }
            this.maxDelayMillis = maxDelayMillis;
            return this;
        }

        public Builder respectRetryAfter(boolean respectRetryAfter) {
            this.respectRetryAfter = respectRetryAfter;
            return this;
        }

        public RetryPolicy build() {
            return new RetryPolicy(this);
        }
    }
}
