package com.sutra.contracts.model;

/**
 * Immutable retry and timeout policy for a workflow step or task instance.
 */
public record RetryPolicy(
        int maxAttempts,
        BackoffStrategy backoffStrategy,
        int backoffSeconds,
        double backoffMultiplier,
        int timeoutSeconds
) {
    public RetryPolicy {
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be >= 1, got: " + maxAttempts);
        }
        if (backoffStrategy == null) {
            throw new IllegalArgumentException("backoffStrategy must not be null");
        }
        if (backoffSeconds < 0) {
            throw new IllegalArgumentException("backoffSeconds must be >= 0, got: " + backoffSeconds);
        }
        if (!Double.isFinite(backoffMultiplier) || backoffMultiplier < 1.0) {
            throw new IllegalArgumentException(
                    "backoffMultiplier must be finite and >= 1.0, got: " + backoffMultiplier);
        }
        if (timeoutSeconds < 1) {
            throw new IllegalArgumentException("timeoutSeconds must be >= 1, got: " + timeoutSeconds);
        }
    }

    /**
     * Returns the canonical default retry policy (3 attempts, exponential 5s x2.0, 300s timeout).
     */
    public static RetryPolicy defaults() {
        return new RetryPolicy(3, BackoffStrategy.EXPONENTIAL, 5, 2.0, 300);
    }
}
