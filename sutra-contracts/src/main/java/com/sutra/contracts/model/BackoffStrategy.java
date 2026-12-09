package com.sutra.contracts.model;

/**
 * Supported delay progression strategies for bounded task retry scheduling.
 */
public enum BackoffStrategy {
    FIXED,
    EXPONENTIAL
}
