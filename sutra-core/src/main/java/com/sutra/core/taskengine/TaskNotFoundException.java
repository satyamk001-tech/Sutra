package com.sutra.core.taskengine;

import java.util.UUID;

/**
 * Raised when a task instance cannot be found for the requested identifier.
 */
public class TaskNotFoundException extends RuntimeException {

    private final UUID taskId;

    public TaskNotFoundException(UUID taskId) {
        super("Task not found: " + taskId);
        this.taskId = taskId;
    }

    public UUID getTaskId() {
        return taskId;
    }
}
