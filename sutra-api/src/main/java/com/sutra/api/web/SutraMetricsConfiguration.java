package com.sutra.api.web;

import com.sutra.contracts.model.RunStatus;
import com.sutra.contracts.model.WorkerStatus;
import com.sutra.core.eventsaudit.OutboxRelayService;
import com.sutra.core.scheduler.ScheduleService;
import com.sutra.core.scheduler.ScheduleStatus;
import com.sutra.core.taskengine.WorkflowRunService;
import com.sutra.core.workermanagement.WorkerRegistryService;
import com.sutra.core.workflow.WorkflowCatalogService;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Registers Micrometer Prometheus gauges for workflow definitions, active workers, runs, and schedules.
 */
@Configuration
@ConditionalOnBean({WorkflowCatalogService.class, WorkerRegistryService.class})
public class SutraMetricsConfiguration {

    @Bean
    public MeterBinder sutraMeterBinder(
            WorkflowCatalogService workflowCatalogService,
            WorkerRegistryService workerRegistryService,
            ObjectProvider<WorkflowRunService> workflowRunServiceProvider,
            ObjectProvider<ScheduleService> scheduleServiceProvider,
            ObjectProvider<OutboxRelayService> outboxRelayServiceProvider
    ) {
        return registry -> {
            Gauge.builder("sutra.workflows.count", workflowCatalogService, WorkflowCatalogService::countWorkflows)
                    .description("Total registered workflow definitions")
                    .register(registry);

            Gauge.builder(
                            "sutra.workers.active",
                            workerRegistryService,
                            svc -> svc.listWorkers(100).stream()
                                    .filter(w -> w.status() == WorkerStatus.ACTIVE)
                                    .count()
                    )
                    .description("Number of active SUTRA worker instances")
                    .register(registry);

            WorkflowRunService runService = workflowRunServiceProvider.getIfAvailable();
            if (runService != null) {
                Gauge.builder(
                                "sutra.runs.running",
                                runService,
                                svc -> svc.listRecentRuns(100).stream()
                                        .filter(r -> r.status() == RunStatus.RUNNING)
                                        .count()
                        )
                        .description("Active running workflow executions among recent runs")
                        .register(registry);
            }

            ScheduleService scheduleService = scheduleServiceProvider.getIfAvailable();
            if (scheduleService != null) {
                Gauge.builder(
                                "sutra.schedules.active",
                                scheduleService,
                                svc -> svc.listSchedules(100).stream()
                                        .filter(s -> s.status() == ScheduleStatus.ACTIVE)
                                        .count()
                        )
                        .description("Number of active workflow cron/delay schedules")
                        .register(registry);
            }

            OutboxRelayService outboxRelayService = outboxRelayServiceProvider.getIfAvailable();
            if (outboxRelayService != null) {
                Gauge.builder(
                                "sutra.outbox.pending",
                                outboxRelayService,
                                OutboxRelayService::countPendingOutboxEvents
                        )
                        .description("Execution events awaiting transactional outbox delivery")
                        .register(registry);
            }
        };
    }
}
