package com.sutra.worker;

import com.sutra.contracts.spi.TaskHandler;
import com.sutra.core.taskengine.TaskDispatchService;
import com.sutra.core.workermanagement.WorkerRegistryService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SutraWorkerRunnerTest {

    @Mock
    private WorkerRegistryService workerRegistryService;

    @Mock
    private TaskDispatchService taskDispatchService;

    @Mock
    private WorkerTaskExecutor workerTaskExecutor;

    @Test
    void registersWorkerAndTransitionsThroughDrainingToStoppedOnShutdown() {
        TaskHandler handler = mock(TaskHandler.class);
        when(handler.taskType()).thenReturn("noop.echo");
        TaskHandlerRegistry registry = new TaskHandlerRegistry(List.of(handler));

        WorkerProperties props = new WorkerProperties();
        props.setEnabled(true);
        props.setWorkerName("worker-lifecycle-test");
        props.setMaxConcurrency(2);
        props.setPollInterval(Duration.ofMillis(25));
        props.setWorkerHeartbeatInterval(Duration.ofSeconds(30));

        UUID workerId = UUID.randomUUID();
        when(workerRegistryService.registerWorker(anyString(), anyString(), anyList(), anyInt()))
                .thenReturn(workerId);
        lenient().when(taskDispatchService.claimNextTask(any(), anyList(), any()))
                .thenReturn(Optional.empty());

        SutraWorkerRunner runner = new SutraWorkerRunner(
                workerRegistryService,
                taskDispatchService,
                registry,
                workerTaskExecutor,
                props
        );

        assertThat(runner.isAutoStartup()).isTrue();
        runner.start();
        assertThat(runner.isRunning()).isTrue();

        runner.stop();
        assertThat(runner.isRunning()).isFalse();

        InOrder order = inOrder(workerRegistryService);
        order.verify(workerRegistryService).registerWorker(
                org.mockito.ArgumentMatchers.eq("worker-lifecycle-test"),
                anyString(),
                org.mockito.ArgumentMatchers.eq(List.of("noop.echo")),
                org.mockito.ArgumentMatchers.eq(2)
        );
        order.verify(workerRegistryService).markDraining(workerId);
        order.verify(workerRegistryService).markStopped(workerId);
    }

    @Test
    void remainsIdleWhenZeroTaskHandlersRegistered() {
        SutraWorkerRunner runner = new SutraWorkerRunner(
                workerRegistryService,
                taskDispatchService,
                new TaskHandlerRegistry(List.of()),
                workerTaskExecutor,
                new WorkerProperties()
        );

        runner.start();
        runner.stop();

        verifyNoInteractions(workerRegistryService);
        verifyNoInteractions(taskDispatchService);
    }
}
