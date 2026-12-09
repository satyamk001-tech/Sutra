package com.sutra.core.taskengine;

import com.sutra.contracts.model.TaskStatus;

import java.util.UUID;

/**
 * Raised when a task transition is disallowed by its current lifecycle state.
 */
public class InvalidTaskStateException extends RuntimeException {

    private final UUID taskId;
    private final TaskStatus currentStatus;

    public InvalidTaskStateException(UUID taskId, TaskStatus currentStatus, String message) {
        super(message);
        this.taskId = taskId;
        this.currentStatus = currentStatus;
    }

    public UUID getTaskId() {
        return taskId;
    }

    public TaskStatus getCurrentStatus() {
        return currentStatus;
    }
}
