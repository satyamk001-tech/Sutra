package com.sutra.contracts.model;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RetryPolicyTest {

    @Test
    void constructsWithExactMinimumValidBoundaryValues() {
        RetryPolicy policy = new RetryPolicy(1, BackoffStrategy.FIXED, 0, 1.0, 1);

        assertThat(policy.maxAttempts()).isEqualTo(1);
        assertThat(policy.backoffStrategy()).isEqualTo(BackoffStrategy.FIXED);
        assertThat(policy.backoffSeconds()).isZero();
        assertThat(policy.backoffMultiplier()).isEqualTo(1.0);
        assertThat(policy.timeoutSeconds()).isEqualTo(1);
    }

    @Test
    void preservesFractionalBackoffMultiplierPrecision() {
        RetryPolicy policy = new RetryPolicy(2, BackoffStrategy.EXPONENTIAL, 10, 1.5, 60);

        assertThat(policy.backoffMultiplier()).isEqualTo(1.5);
    }

    @Test
    void defaultsReturnsCanonicalPolicy() {
        RetryPolicy defaults = RetryPolicy.defaults();

        assertThat(defaults.maxAttempts()).isEqualTo(3);
        assertThat(defaults.backoffStrategy()).isEqualTo(BackoffStrategy.EXPONENTIAL);
        assertThat(defaults.backoffSeconds()).isEqualTo(5);
        assertThat(defaults.backoffMultiplier()).isEqualTo(2.0);
        assertThat(defaults.timeoutSeconds()).isEqualTo(300);
    }

    @Test
    void rejectsMaxAttemptsBelowMinimum() {
        assertThatThrownBy(() -> new RetryPolicy(0, BackoffStrategy.FIXED, 0, 1.0, 1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsNullBackoffStrategy() {
        assertThatThrownBy(() -> new RetryPolicy(1, null, 0, 1.0, 1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsNegativeBackoffSeconds() {
        assertThatThrownBy(() -> new RetryPolicy(1, BackoffStrategy.FIXED, -1, 1.0, 1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsBackoffMultiplierBelowOne() {
        assertThatThrownBy(() -> new RetryPolicy(1, BackoffStrategy.EXPONENTIAL, 0, 0.99, 1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsNonFiniteBackoffMultipliers() {
        assertThatThrownBy(() -> new RetryPolicy(1, BackoffStrategy.EXPONENTIAL, 0, Double.NaN, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RetryPolicy(1, BackoffStrategy.EXPONENTIAL, 0, Double.POSITIVE_INFINITY, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RetryPolicy(1, BackoffStrategy.EXPONENTIAL, 0, Double.NEGATIVE_INFINITY, 1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsTimeoutSecondsBelowMinimum() {
        assertThatThrownBy(() -> new RetryPolicy(1, BackoffStrategy.FIXED, 0, 1.0, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
