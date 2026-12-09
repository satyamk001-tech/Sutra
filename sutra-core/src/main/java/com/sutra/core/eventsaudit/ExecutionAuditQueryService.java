package com.sutra.core.eventsaudit;

import java.util.List;
import java.util.UUID;

/**
 * Public boundary facade for querying persisted workflow execution audit events.
 */
public interface ExecutionAuditQueryService {

    /**
     * Returns the number of execution events recorded for the given workflow run.
     */
    long countEventsForRun(UUID runId);

    /**
     * Lists distinct event types recorded for the given workflow run in chronological order.
     */
    List<String> listEventTypesForRun(UUID runId);
}
