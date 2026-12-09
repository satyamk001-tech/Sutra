package com.sutra.api.scheduler;

import com.sutra.core.scheduler.ScheduleService;
import com.sutra.core.scheduler.ScheduleView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * REST endpoints for creating, listing, pausing, and resuming workflow schedules.
 */
@RestController
@ConditionalOnProperty(prefix = "sutra.api.modules.scheduler", name = "enabled", havingValue = "true", matchIfMissing = true)
@Tag(name = "Workflow Schedules", description = "Create, inspect, pause, and resume scheduled workflow triggers")
public class ScheduleController {

    private final ScheduleService scheduleService;

    public ScheduleController(ScheduleService scheduleService) {
        this.scheduleService = Objects.requireNonNull(scheduleService, "scheduleService must not be null");
    }

    @PostMapping({"/api/workflows/{workflowId}/schedules", "/api/v1/workflows/{workflowId}/schedules"})
    @Operation(summary = "Create a recurring CRON or delayed workflow schedule")
    public ResponseEntity<ScheduleResponse> createSchedule(
            @PathVariable UUID workflowId,
            @Valid @RequestBody CreateScheduleRequest request
    ) {
        ScheduleView created = scheduleService.createSchedule(request.toCommand(workflowId));
        URI location = URI.create("/api/schedules/" + created.id());
        return ResponseEntity.created(location).body(ScheduleResponse.from(created));
    }

    @GetMapping({"/api/schedules", "/api/v1/schedules"})
    @Operation(summary = "List workflow schedules ordered newest-first")
    public ResponseEntity<List<ScheduleResponse>> listSchedules(
            @RequestParam(name = "limit", defaultValue = "25") int limit
    ) {
        List<ScheduleResponse> schedules = scheduleService.listSchedules(limit).stream()
                .map(ScheduleResponse::from)
                .toList();
        return ResponseEntity.ok(schedules);
    }

    @GetMapping({"/api/schedules/{scheduleId}", "/api/v1/schedules/{scheduleId}"})
    @Operation(summary = "Inspect schedule status and next trigger timestamp")
    public ResponseEntity<ScheduleResponse> getSchedule(@PathVariable UUID scheduleId) {
        return ResponseEntity.ok(ScheduleResponse.from(scheduleService.getSchedule(scheduleId)));
    }

    @PostMapping({"/api/schedules/{scheduleId}/pause", "/api/v1/schedules/{scheduleId}/pause"})
    @Operation(summary = "Pause an active workflow schedule")
    public ResponseEntity<ScheduleResponse> pauseSchedule(@PathVariable UUID scheduleId) {
        return ResponseEntity.ok(ScheduleResponse.from(scheduleService.pauseSchedule(scheduleId)));
    }

    @PostMapping({"/api/schedules/{scheduleId}/resume", "/api/v1/schedules/{scheduleId}/resume"})
    @Operation(summary = "Resume a paused workflow schedule")
    public ResponseEntity<ScheduleResponse> resumeSchedule(@PathVariable UUID scheduleId) {
        return ResponseEntity.ok(ScheduleResponse.from(scheduleService.resumeSchedule(scheduleId)));
    }
}
