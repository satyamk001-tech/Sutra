package com.sutra.worker;

import com.sutra.contracts.spi.TaskContext;
import com.sutra.contracts.spi.TaskHandler;
import com.sutra.contracts.spi.TaskResult;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TaskHandlerRegistryTest {

    @Test
    void registersUniqueHandlersAndRejectsDuplicates() {
        TaskHandler h1 = new StubHandler("payment.validate");
        TaskHandler h2 = new StubHandler("inventory.reserve");

        TaskHandlerRegistry registry = new TaskHandlerRegistry(List.of(h1, h2));
        assertThat(registry.supportedTaskTypes()).containsExactly("payment.validate", "inventory.reserve");
        assertThat(registry.findHandler("payment.validate")).contains(h1);
        assertThat(registry.findHandler("unknown")).isEmpty();

        assertThatThrownBy(() -> new TaskHandlerRegistry(List.of(h1, new StubHandler("payment.validate"))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Duplicate TaskHandler");
    }

    private record StubHandler(String taskType) implements TaskHandler {
        @Override
        public TaskResult execute(TaskContext context) {
            return TaskResult.success("{}");
        }
    }
}
