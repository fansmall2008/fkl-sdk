package com.fkl.sdk;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RetryPolicyTest {

    @Test
    void defaultsUseExponentialBackoff() {
        RetryPolicy policy = RetryPolicy.defaults();
        assertEquals(3, policy.maxAttempts());
        assertEquals(500L, policy.delayMillis(1, null));
        assertEquals(1_000L, policy.delayMillis(2, null));
        assertEquals(2_000L, policy.delayMillis(3, null));
    }

    @Test
    void delayIsCappedAtMaxDelay() {
        RetryPolicy policy = RetryPolicy.builder()
                .baseDelayMillis(100)
                .maxDelayMillis(250)
                .build();
        assertEquals(100L, policy.delayMillis(1, null));
        assertEquals(200L, policy.delayMillis(2, null));
        assertEquals(250L, policy.delayMillis(3, null));
        assertEquals(250L, policy.delayMillis(4, null));
    }

    @Test
    void retryAfterHeaderTakesPrecedence() {
        RetryPolicy policy = RetryPolicy.defaults();
        assertEquals(3_000L, policy.delayMillis(1, "3"));
        assertEquals(3_000L, policy.delayMillis(1, " 3 "));
        assertEquals(0L, policy.delayMillis(1, "0"));
    }

    @Test
    void invalidRetryAfterFallsBackToBackoff() {
        RetryPolicy policy = RetryPolicy.defaults();
        assertEquals(500L, policy.delayMillis(1, "soon"));
        assertEquals(500L, policy.delayMillis(1, "-5"));
    }

    @Test
    void retryAfterCanBeDisabled() {
        RetryPolicy policy = RetryPolicy.builder()
                .baseDelayMillis(10)
                .respectRetryAfter(false)
                .build();
        assertEquals(10L, policy.delayMillis(1, "5"));
    }

    @Test
    void nonePolicyDisablesRetries() {
        assertEquals(1, RetryPolicy.none().maxAttempts());
    }

    @Test
    void retryableStatusesAre429And5xx() {
        RetryPolicy policy = RetryPolicy.defaults();
        assertTrue(policy.isRetryableStatus(429));
        assertTrue(policy.isRetryableStatus(500));
        assertTrue(policy.isRetryableStatus(503));
        assertTrue(policy.isRetryableStatus(599));
        assertFalse(policy.isRetryableStatus(200));
        assertFalse(policy.isRetryableStatus(302));
        assertFalse(policy.isRetryableStatus(400));
        assertFalse(policy.isRetryableStatus(401));
        assertFalse(policy.isRetryableStatus(404));
        assertFalse(policy.isRetryableStatus(416));
        assertFalse(policy.isRetryableStatus(600));
    }

    @Test
    void builderRejectsInvalidValues() {
        assertThrows(IllegalArgumentException.class, () -> RetryPolicy.builder().maxAttempts(0));
        assertThrows(IllegalArgumentException.class, () -> RetryPolicy.builder().baseDelayMillis(-1));
        assertThrows(IllegalArgumentException.class, () -> RetryPolicy.builder().maxDelayMillis(-1));
    }
}
