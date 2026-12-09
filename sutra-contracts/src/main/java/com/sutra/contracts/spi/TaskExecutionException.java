package com.sutra.contracts.spi;

/**
 * Runtime exception raised by a {@link TaskHandler} to signal a retryable or terminal failure.
 */
public class TaskExecutionException extends RuntimeException {

    private final boolean retryable;

    public TaskExecutionException(String message, boolean retryable) {
        super(message);
        this.retryable = retryable;
    }

    public TaskExecutionException(String message, Throwable cause, boolean retryable) {
        super(message, cause);
        this.retryable = retryable;
    }

    /**
     * Returns whether this failure is eligible for automatic retry.
     */
    public boolean isRetryable() {
        return retryable;
    }
}
