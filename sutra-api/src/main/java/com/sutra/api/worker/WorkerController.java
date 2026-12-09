package com.sutra.api.worker;

import com.sutra.contracts.model.WorkerStatus;
import com.sutra.core.workermanagement.WorkerRegistryService;
import com.sutra.core.workermanagement.WorkerView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * REST endpoint exposing registered worker nodes and heartbeat liveness state.
 */
@RestController
@RequestMapping({"/api/workers", "/api/v1/workers"})
@ConditionalOnProperty(prefix = "sutra.api.modules.workers", name = "enabled", havingValue = "true", matchIfMissing = true)
@Tag(name = "Worker Fleet", description = "Inspect registered workers, supported task types, and heartbeat status")
public class WorkerController {

    private final WorkerRegistryService workerRegistryService;

    public WorkerController(WorkerRegistryService workerRegistryService) {
        this.workerRegistryService = Objects.requireNonNull(
                workerRegistryService, "workerRegistryService must not be null");
    }

    @GetMapping
    @Operation(summary = "List registered workers ordered by most recent registration")
    public ResponseEntity<List<WorkerResponse>> listWorkers(
            @RequestParam(name = "limit", defaultValue = "25") int limit
    ) {
        List<WorkerResponse> workers = workerRegistryService.listWorkers(limit).stream()
                .map(WorkerResponse::from)
                .toList();
        return ResponseEntity.ok(workers);
    }

    public record WorkerResponse(
            UUID id,
            String workerName,
            String host,
            List<String> supportedTaskTypes,
            int maxConcurrency,
            WorkerStatus status,
            Instant registeredAt,
            Instant lastHeartbeatAt,
            Instant stoppedAt
    ) {
        public static WorkerResponse from(WorkerView view) {
            return new WorkerResponse(
                    view.id(),
                    view.workerName(),
                    view.host(),
                    view.supportedTaskTypes(),
                    view.maxConcurrency(),
                    view.status(),
                    view.registeredAt(),
                    view.lastHeartbeatAt(),
                    view.stoppedAt()
            );
        }
    }
}
