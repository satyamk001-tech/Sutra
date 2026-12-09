package com.sutra.worker;

import com.sutra.contracts.spi.TaskHandler;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Discovers {@link TaskHandler} Spring beans and indexes them by unique {@code taskType}.
 */
@Component
public class TaskHandlerRegistry {

    private final Map<String, TaskHandler> handlersByType;

    public TaskHandlerRegistry(List<TaskHandler> handlers) {
        Map<String, TaskHandler> map = new LinkedHashMap<>();
        if (handlers != null) {
            for (TaskHandler handler : handlers) {
                if (handler == null || handler.taskType() == null || handler.taskType().isBlank()) {
                    throw new IllegalStateException("Registered TaskHandler must declare a non-blank taskType");
                }
                String taskType = handler.taskType().trim();
                TaskHandler existing = map.putIfAbsent(taskType, handler);
                if (existing != null) {
                    throw new IllegalStateException("Duplicate TaskHandler registered for taskType: " + taskType);
                }
            }
        }
        this.handlersByType = Collections.unmodifiableMap(map);
    }

    public List<String> supportedTaskTypes() {
        return List.copyOf(handlersByType.keySet());
    }

    public Optional<TaskHandler> findHandler(String taskType) {
        if (taskType == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(handlersByType.get(taskType.trim()));
    }
}
