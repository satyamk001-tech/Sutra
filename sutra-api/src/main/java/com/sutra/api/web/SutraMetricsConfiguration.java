package com.sutra.api.web;

import com.sutra.contracts.model.WorkerStatus;
import com.sutra.core.workermanagement.WorkerRegistryService;
import com.sutra.core.workflow.WorkflowCatalogService;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Registers Micrometer Prometheus gauges for workflow definitions and active workers.
 */
@Configuration
@ConditionalOnBean({WorkflowCatalogService.class, WorkerRegistryService.class})
public class SutraMetricsConfiguration {

    @Bean
    public MeterBinder sutraMeterBinder(
            WorkflowCatalogService workflowCatalogService,
            WorkerRegistryService workerRegistryService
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
        };
    }
}
