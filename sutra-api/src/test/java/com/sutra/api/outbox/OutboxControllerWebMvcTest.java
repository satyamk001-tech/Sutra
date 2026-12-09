package com.sutra.api.outbox;

import com.sutra.api.web.SutraApiExceptionHandler;
import com.sutra.api.web.SutraSecurityConfig;
import com.sutra.contracts.model.AggregateType;
import com.sutra.contracts.model.OutboxStatus;
import com.sutra.core.eventsaudit.ExecutionEventView;
import com.sutra.core.eventsaudit.OutboxRelayService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = OutboxController.class)
@Import({SutraApiExceptionHandler.class, SutraSecurityConfig.class})
class OutboxControllerWebMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JsonMapper jsonMapper;

    @MockitoBean
    private OutboxRelayService outboxRelayService;

    @Test
    void returnsOutboxPendingAndDeadLetterStatsRelaysAndReplaysDlq() throws Exception {
        UUID dlqEventId = UUID.randomUUID();
        when(outboxRelayService.countPendingOutboxEvents()).thenReturn(4L, 1L);
        when(outboxRelayService.countDeadLetterOutboxEvents()).thenReturn(2L);
        when(outboxRelayService.relayPendingEvents(25)).thenReturn(3);
        when(outboxRelayService.listDeadLetterEvents(10)).thenReturn(List.of(new ExecutionEventView(
                10L, dlqEventId, AggregateType.RUN, UUID.randomUUID(), UUID.randomUUID(), null,
                "RUN_FAILED", jsonMapper.createObjectNode(), Instant.parse("2026-12-09T12:00:00Z"),
                OutboxStatus.DEAD_LETTERED, null
        )));
        when(outboxRelayService.replayDeadLetterEvent(dlqEventId)).thenReturn(true);

        mockMvc.perform(get("/api/outbox/stats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pendingCount").value(4))
                .andExpect(jsonPath("$.deadLetterCount").value(2));

        mockMvc.perform(post("/api/outbox/relay?batchSize=25"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.relayedCount").value(3))
                .andExpect(jsonPath("$.remainingPendingCount").value(1));

        mockMvc.perform(get("/api/outbox/dead-letters?limit=10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].eventId").value(dlqEventId.toString()))
                .andExpect(jsonPath("$[0].outboxStatus").value("DEAD_LETTERED"));

        mockMvc.perform(post("/api/outbox/dead-letters/{eventId}/replay", dlqEventId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.eventId").value(dlqEventId.toString()))
                .andExpect(jsonPath("$.outboxStatus").value("PENDING"));
    }
}
