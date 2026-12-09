package com.sutra.contracts.spi;

/**
 * Service provider interface implemented by worker task handlers.
 * Implementations execute claimed tasks outside any database transaction.
 */
public interface TaskHandler {

    /**
     * Returns the unique task type identifier handled by this implementation.
     */
    String taskType();

    /**
     * Executes the task for the supplied execution context.
     */
    TaskResult execute(TaskContext context);
}
