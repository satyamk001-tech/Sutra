package com.sutra.worker;

import com.sutra.contracts.dto.ClaimedTask;
import com.sutra.contracts.dto.HeartbeatResult;
import com.sutra.contracts.model.RunStatus;
import com.sutra.contracts.spi.StaleLeaseException;
import com.sutra.contracts.spi.TaskContext;
import com.sutra.contracts.spi.TaskExecutionException;
import com.sutra.contracts.spi.TaskHandler;
import com.sutra.contracts.spi.TaskResult;
import com.sutra.core.taskengine.TaskDispatchService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WorkerTaskExecutorTest {

    @Mock
    private TaskDispatchService taskDispatchService;

    private WorkerProperties properties;
    private WorkerTaskExecutor executor;

    @BeforeEach
    void setUp() {
        properties = new WorkerProperties();
        properties.setMaxConcurrency(2);
        properties.setLeaseDuration(Duration.ofSeconds(10));
        properties.setLeaseHeartbeatInterval(Duration.ofMillis(100));
    }

    @AfterEach
    void tearDown() {
        if (executor != null) {
            executor.destroy();
        }
    }

    @Test
    void executesHandlerOutsideTransactionAndCompletesWithDeterministicIdempotencyKey() {
        UUID workerId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        ClaimedTask claimed = claimed(taskId, runId, "payment.validate", 1L);

        TaskHandler handler = new TaskHandler() {
            @Override
            public String taskType() {
                return "payment.validate";
            }

            @Override
            public TaskResult execute(TaskContext context) {
                assertThat(context.idempotencyKey()).isEqualTo(runId + ":" + taskId);
                return TaskResult.success("{\"charged\":true}");
            }
        };

        executor = new WorkerTaskExecutor(new TaskHandlerRegistry(List.of(handler)), taskDispatchService, properties);
        executor.executeClaimedTask(workerId, claimed);

        verify(taskDispatchService).completeTask(taskId, workerId, 1L, "{\"charged\":true}");
    }

    @Test
    void forwardsNonRetryableTaskExecutionExceptionAndIgnoresStaleCompletion() {
        UUID workerId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();

        TaskHandler failingHandler = new TaskHandler() {
            @Override
            public String taskType() {
                return "payment.validate";
            }

            @Override
            public TaskResult execute(TaskContext context) {
                throw new TaskExecutionException("invalid card", false);
            }
        };

        executor = new WorkerTaskExecutor(
                new TaskHandlerRegistry(List.of(failingHandler)),
                taskDispatchService,
                properties
        );
        executor.executeClaimedTask(workerId, claimed(taskId, runId, "payment.validate", 1L));

        verify(taskDispatchService).failTask(eq(taskId), eq(workerId), eq(1L), eq("invalid card"), any(), eq(false));

        TaskHandler staleHandler = new TaskHandler() {
            @Override
            public String taskType() {
                return "payment.validate";
            }

            @Override
            public TaskResult execute(TaskContext context) {
                return TaskResult.success("{}");
            }
        };
        executor.destroy();
        executor = new WorkerTaskExecutor(
                new TaskHandlerRegistry(List.of(staleHandler)),
                taskDispatchService,
                properties
        );
        doThrow(new StaleLeaseException(taskId, 1L))
                .when(taskDispatchService).completeTask(taskId, workerId, 1L, "{}");

        executor.executeClaimedTask(workerId, claimed(taskId, runId, "payment.validate", 1L));
    }

    @Test
    void interruptsLongRunningHandlerWhenLeaseHeartbeatSignalsCancellation() {
        UUID workerId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();

        when(taskDispatchService.renewLease(eq(taskId), eq(workerId), eq(1L), any()))
                .thenReturn(HeartbeatResult.lost(true, RunStatus.CANCELLING));

        TaskHandler slowHandler = new TaskHandler() {
            @Override
            public String taskType() {
                return "slow.task";
            }

            @Override
            public TaskResult execute(TaskContext context) {
                try {
                    Thread.sleep(2000L);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
                return TaskResult.success("{}");
            }
        };

        executor = new WorkerTaskExecutor(
                new TaskHandlerRegistry(List.of(slowHandler)),
                taskDispatchService,
                properties
        );
        executor.executeClaimedTask(workerId, claimed(taskId, runId, "slow.task", 1L));

        verify(taskDispatchService).renewLease(eq(taskId), eq(workerId), eq(1L), any());
    }

    @Test
    void failsTaskAsRetryableWhenExecutionExceedsStepTimeoutSeconds() {
        UUID workerId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();

        lenient().when(taskDispatchService.renewLease(eq(taskId), eq(workerId), eq(1L), any()))
                .thenReturn(HeartbeatResult.renewed(RunStatus.RUNNING, Instant.now().plusSeconds(30)));

        TaskHandler timedOutHandler = new TaskHandler() {
            @Override
            public String taskType() {
                return "timed.slow";
            }

            @Override
            public TaskResult execute(TaskContext context) {
                try {
                    Thread.sleep(2500L);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
                return TaskResult.success("{\"late\":true}");
            }
        };

        executor = new WorkerTaskExecutor(
                new TaskHandlerRegistry(List.of(timedOutHandler)),
                taskDispatchService,
                properties
        );
        ClaimedTask shortTimeoutTask = new ClaimedTask(
                taskId, runId, "step-timeout", "timed.slow", "{}",
                1, 3, 1L, Instant.now().plusSeconds(30), 1
        );

        executor.executeClaimedTask(workerId, shortTimeoutTask);

        verify(taskDispatchService).failTask(
                eq(taskId),
                eq(workerId),
                eq(1L),
                argThat(msg -> msg.contains("timeout of 1s")),
                any(),
                eq(true)
        );
    }

    @Test
    void bindsAndRestoresStructuredMdcContextAcrossTaskExecution() {
        UUID workerId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        MDC.put("trace", "outer-span");

        try {
            TaskHandler mdcCheckingHandler = new TaskHandler() {
                @Override
                public String taskType() {
                    return "mdc.check";
                }

                @Override
                public TaskResult execute(TaskContext context) {
                    assertThat(MDC.get("sutra.workerId")).isEqualTo(workerId.toString());
                    assertThat(MDC.get("sutra.runId")).isEqualTo(runId.toString());
                    assertThat(MDC.get("sutra.taskId")).isEqualTo(taskId.toString());
                    assertThat(MDC.get("sutra.stepKey")).isEqualTo("step-1");
                    assertThat(MDC.get("sutra.fencingToken")).isEqualTo("7");
                    assertThat(MDC.get("sutra.tenantId")).isEqualTo("acme-corp");
                    assertThat(MDC.get("traceId")).isEqualTo("4bf92f3577b34da6a3ce929d0e0e4736");
                    assertThat(MDC.get("trace")).isEqualTo("outer-span");
                    return TaskResult.success("{\"ok\":true}");
                }
            };

            executor = new WorkerTaskExecutor(
                    new TaskHandlerRegistry(List.of(mdcCheckingHandler)),
                    taskDispatchService,
                    properties
            );
            ClaimedTask tracedTask = new ClaimedTask(
                    taskId, runId, "step-1", "mdc.check", "{}", 1, 3, 7L,
                    Instant.now().plusSeconds(30), 300,
                    "acme-corp", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"
            );
            executor.executeClaimedTask(workerId, tracedTask);

            assertThat(MDC.get("trace")).isEqualTo("outer-span");
            assertThat(MDC.get("sutra.workerId")).isNull();
            assertThat(MDC.get("sutra.taskId")).isNull();
            assertThat(MDC.get("traceId")).isNull();
        } finally {
            MDC.clear();
        }
    }

    private static ClaimedTask claimed(UUID taskId, UUID runId, String taskType, long fencingToken) {
        return new ClaimedTask(
                taskId,
                runId,
                "step-1",
                taskType,
                "{}",
                1,
                3,
                fencingToken,
                Instant.now().plusSeconds(30)
        );
    }
}
