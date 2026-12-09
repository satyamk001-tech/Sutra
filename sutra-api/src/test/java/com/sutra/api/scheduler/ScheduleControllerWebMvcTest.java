package com.sutra.api.scheduler;

import com.sutra.api.web.SutraApiExceptionHandler;
import com.sutra.api.web.SutraSecurityConfig;
import com.sutra.core.scheduler.InvalidScheduleException;
import com.sutra.core.scheduler.MisfirePolicy;
import com.sutra.core.scheduler.ScheduleNotFoundException;
import com.sutra.core.scheduler.ScheduleService;
import com.sutra.core.scheduler.ScheduleStatus;
import com.sutra.core.scheduler.ScheduleType;
import com.sutra.core.scheduler.ScheduleView;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = ScheduleController.class)
@Import({SutraApiExceptionHandler.class, SutraSecurityConfig.class})
class ScheduleControllerWebMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JsonMapper jsonMapper;

    @MockitoBean
    private ScheduleService scheduleService;

    @Test
    void createsListsPausesAndResumesSchedulesWithProblemDetailValidation() throws Exception {
        UUID workflowId = UUID.randomUUID();
        UUID scheduleId = UUID.randomUUID();
        UUID missingId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-09T10:00:00Z");

        ScheduleView activeView = new ScheduleView(
                scheduleId, workflowId, "nightly-orders", ScheduleType.CRON, "0 0 * * * *",
                "UTC", MisfirePolicy.SKIP, jsonMapper.createObjectNode().put("batch", "nightly"),
                ScheduleStatus.ACTIVE, now.plusSeconds(3600), null, null, 0L, now, now
        );
        ScheduleView pausedView = new ScheduleView(
                scheduleId, workflowId, "nightly-orders", ScheduleType.CRON, "0 0 * * * *",
                "UTC", MisfirePolicy.SKIP, jsonMapper.createObjectNode().put("batch", "nightly"),
                ScheduleStatus.PAUSED, now.plusSeconds(3600), null, null, 0L, now, now
        );

        when(scheduleService.createSchedule(any()))
                .thenReturn(activeView)
                .thenThrow(new InvalidScheduleException("Invalid cron expression: bad"));
        when(scheduleService.listSchedules(25)).thenReturn(List.of(activeView));
        when(scheduleService.pauseSchedule(scheduleId)).thenReturn(pausedView);
        when(scheduleService.getSchedule(missingId)).thenThrow(new ScheduleNotFoundException(missingId));

        String payload = """
                {
                  "name": "nightly-orders",
                  "scheduleType": "CRON",
                  "cronExpression": "0 * * * *",
                  "zoneId": "UTC",
                  "misfirePolicy": "SKIP",
                  "inputPayload": { "batch": "nightly" }
                }
                """;

        mockMvc.perform(post("/api/workflows/{workflowId}/schedules", workflowId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/schedules/" + scheduleId))
                .andExpect(jsonPath("$.name").value("nightly-orders"))
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        mockMvc.perform(post("/api/workflows/{workflowId}/schedules", workflowId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("urn:sutra:problem:invalid-schedule"));

        mockMvc.perform(get("/api/schedules"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(scheduleId.toString()));

        mockMvc.perform(post("/api/schedules/{scheduleId}/pause", scheduleId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PAUSED"));

        mockMvc.perform(get("/api/schedules/{scheduleId}", missingId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value("urn:sutra:problem:schedule-not-found"));
    }
}
