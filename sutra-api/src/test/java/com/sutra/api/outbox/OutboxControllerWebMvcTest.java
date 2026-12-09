package com.sutra.api.outbox;

import com.sutra.api.web.SutraApiExceptionHandler;
import com.sutra.core.eventsaudit.OutboxRelayService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = OutboxController.class)
@Import(SutraApiExceptionHandler.class)
class OutboxControllerWebMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private OutboxRelayService outboxRelayService;

    @Test
    void returnsOutboxPendingStatsAndRelaysBatches() throws Exception {
        when(outboxRelayService.countPendingOutboxEvents()).thenReturn(4L, 1L);
        when(outboxRelayService.relayPendingEvents(25)).thenReturn(3);

        mockMvc.perform(get("/api/outbox/stats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pendingCount").value(4));

        mockMvc.perform(post("/api/outbox/relay?batchSize=25"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.relayedCount").value(3))
                .andExpect(jsonPath("$.remainingPendingCount").value(1));
    }
}
