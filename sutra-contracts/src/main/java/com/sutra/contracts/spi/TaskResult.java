package com.sutra.contracts.spi;

/**
 * Outcome returned by {@link TaskHandler#execute(TaskContext)}.
 */
public record TaskResult(
        boolean succeeded,
        String outputPayloadJson,
        String errorMessage,
        boolean retryable
) {
    /**
     * Creates a successful task result carrying an optional JSON output payload.
     */
    public static TaskResult success(String outputPayloadJson) {
        return new TaskResult(true, outputPayloadJson == null ? "{}" : outputPayloadJson, null, false);
    }

    /**
     * Creates a failed task result indicating whether the failure may be retried.
     */
    public static TaskResult failure(String errorMessage, boolean retryable) {
        return new TaskResult(
                false,
                null,
                errorMessage == null ? "Task execution failed" : errorMessage,
                retryable);
    }
}
