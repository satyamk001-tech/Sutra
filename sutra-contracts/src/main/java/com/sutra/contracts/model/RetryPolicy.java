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
    public static RetryPolicy defaults() {
        return new RetryPolicy(0, null, -1, 0.0, 0);
    }
}
