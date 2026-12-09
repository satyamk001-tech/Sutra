package com.sutra.api.worker;

import com.sutra.contracts.model.WorkerStatus;
import com.sutra.core.workermanagement.WorkerRegistryService;
import com.sutra.core.workermanagement.WorkerView;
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
@RequestMapping("/api/workers")
public class WorkerController {

    private final WorkerRegistryService workerRegistryService;

    public WorkerController(WorkerRegistryService workerRegistryService) {
        this.workerRegistryService = Objects.requireNonNull(
                workerRegistryService, "workerRegistryService must not be null");
    }

    @GetMapping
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
