package com.sutra.api;

import com.sutra.api.outbox.OutboxController.OutboxRelayResponse;
import com.sutra.api.outbox.OutboxController.OutboxStatsResponse;
import com.sutra.api.run.ExecutionEventResponse;
import com.sutra.api.run.WorkflowRunResponse;
import com.sutra.api.scheduler.ScheduleResponse;
import com.sutra.api.workflow.WorkflowResponse;
import com.sutra.core.scheduler.ScheduleService;
import com.sutra.core.scheduler.ScheduleStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.client.RestClient;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        classes = SutraApiApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "sutra.bootstrap.seed-order-workflow=false",
                "sutra.scheduler.enabled=false",
                "sutra.outbox.enabled=false"
        }
)
@Import(PostgresTestConfig.class)
class ScheduleAndOutboxIT {

    @LocalServerPort
    private int port;

    @Autowired
    private ScheduleService scheduleService;

    @Autowired
    private JdbcClient jdbcClient;

    @AfterEach
    void cleanup() {
        jdbcClient.sql("DELETE FROM execution_events").update();
        jdbcClient.sql("DELETE FROM task_dependencies").update();
        jdbcClient.sql("DELETE FROM tasks").update();
        jdbcClient.sql("DELETE FROM workflow_schedules").update();
        jdbcClient.sql("DELETE FROM workflow_runs").update();
        jdbcClient.sql("DELETE FROM workflow_edges").update();
        jdbcClient.sql("DELETE FROM workflow_steps").update();
        jdbcClient.sql("DELETE FROM workflows").update();
    }

    @Test
    void persistsSchedulesFiresDueTriggerAndRelaysExecutionEventsFromOutbox() {
        RestClient client = RestClient.create("http://localhost:" + port);

        WorkflowResponse workflow = client.post()
                .uri("/api/workflows")
                .contentType(MediaType.APPLICATION_JSON)
                .body("""
                        {
                          "name": "scheduled-order-it",
                          "steps": [
                            { "stepKey": "echo", "name": "Echo", "taskType": "noop.echo" }
                          ],
                          "edges": []
                        }
                        """)
                .retrieve()
                .body(WorkflowResponse.class);
        assertThat(workflow).isNotNull();

        ResponseEntity<ScheduleResponse> createdSchedule = client.post()
                .uri("/api/workflows/{workflowId}/schedules", workflow.id())
                .contentType(MediaType.APPLICATION_JSON)
                .body("""
                        {
                          "name": "nightly-echo",
                          "scheduleType": "DELAYED",
                          "delaySeconds": 30,
                          "zoneId": "UTC",
                          "misfirePolicy": "FIRE_NOW",
                          "inputPayload": { "tenant": "it-test" }
                        }
                        """)
                .retrieve()
                .toEntity(ScheduleResponse.class);
        assertThat(createdSchedule.getStatusCode().value()).isEqualTo(201);
        ScheduleResponse schedule = createdSchedule.getBody();
        assertThat(schedule).isNotNull();
        assertThat(schedule.status()).isEqualTo(ScheduleStatus.ACTIVE);

        ScheduleResponse paused = client.post()
                .uri("/api/schedules/{scheduleId}/pause", schedule.id())
                .retrieve()
                .body(ScheduleResponse.class);
        assertThat(paused).isNotNull();
        assertThat(paused.status()).isEqualTo(ScheduleStatus.PAUSED);

        ScheduleResponse resumed = client.post()
                .uri("/api/schedules/{scheduleId}/resume", schedule.id())
                .retrieve()
                .body(ScheduleResponse.class);
        assertThat(resumed).isNotNull();
        assertThat(resumed.status()).isEqualTo(ScheduleStatus.ACTIVE);

        jdbcClient.sql("""
                        UPDATE workflow_schedules
                        SET next_fire_at = clock_timestamp() - INTERVAL '5 seconds'
                        WHERE id = :id
                        """)
                .param("id", schedule.id())
                .update();

        int fired = scheduleService.fireDueSchedules();
        assertThat(fired).isEqualTo(1);

        ScheduleResponse completedSchedule = client.get()
                .uri("/api/schedules/{scheduleId}", schedule.id())
                .retrieve()
                .body(ScheduleResponse.class);
        assertThat(completedSchedule).isNotNull();
        assertThat(completedSchedule.status()).isEqualTo(ScheduleStatus.COMPLETED);
        assertThat(completedSchedule.fireCount()).isEqualTo(1L);
        assertThat(completedSchedule.lastRunId()).isNotNull();

        WorkflowRunResponse triggeredRun = client.get()
                .uri("/api/runs/{runId}", completedSchedule.lastRunId())
                .retrieve()
                .body(WorkflowRunResponse.class);
        assertThat(triggeredRun).isNotNull();
        assertThat(triggeredRun.triggerType()).isEqualTo("SCHEDULE");

        OutboxStatsResponse statsBefore = client.get()
                .uri("/api/outbox/stats")
                .retrieve()
                .body(OutboxStatsResponse.class);
        assertThat(statsBefore).isNotNull();
        assertThat(statsBefore.pendingCount()).isGreaterThanOrEqualTo(2L);

        OutboxRelayResponse relayed = client.post()
                .uri("/api/outbox/relay?batchSize=50")
                .retrieve()
                .body(OutboxRelayResponse.class);
        assertThat(relayed).isNotNull();
        assertThat(relayed.relayedCount()).isGreaterThanOrEqualTo(2);
        assertThat(relayed.remainingPendingCount()).isZero();

        List<ExecutionEventResponse> events = client.get()
                .uri("/api/runs/{runId}/events", completedSchedule.lastRunId())
                .retrieve()
                .body(new ParameterizedTypeReference<>() {
                });
        assertThat(events).isNotEmpty();
        assertThat(events).allSatisfy(evt -> {
            assertThat(evt.outboxStatus().name()).isEqualTo("PUBLISHED");
            assertThat(evt.publishedAt()).isNotNull();
        });
    }
}
