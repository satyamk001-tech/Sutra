package com.sutra.core.scheduler;

/**
 * Raised when schedule parameters (cron syntax, zone ID, or fire delay) are invalid.
 */
public class InvalidScheduleException extends RuntimeException {

    public InvalidScheduleException(String message) {
        super(message);
    }

    public InvalidScheduleException(String message, Throwable cause) {
        super(message, cause);
    }
}
