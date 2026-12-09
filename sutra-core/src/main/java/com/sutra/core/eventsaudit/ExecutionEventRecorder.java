package com.sutra.core.eventsaudit;

import java.util.List;

/**
 * Same-transaction audit writer for appending domain events into {@code execution_events}.
 */
public interface ExecutionEventRecorder {

    void recordEvent(RecordExecutionEventCommand command);

    void recordEvents(List<RecordExecutionEventCommand> commands);
}
