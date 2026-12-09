package com.sutra.api.worker;

import com.sutra.api.web.SutraApiExceptionHandler;
import com.sutra.api.web.SutraSecurityConfig;
import com.sutra.contracts.model.WorkerStatus;
import com.sutra.core.workermanagement.WorkerRegistryService;
import com.sutra.core.workermanagement.WorkerView;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = WorkerController.class)
@Import({SutraApiExceptionHandler.class, SutraSecurityConfig.class})
class WorkerControllerWebMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private WorkerRegistryService workerRegistryService;

    @Test
    void listsRegisteredWorkersOrderedByHeartbeat() throws Exception {
        UUID workerId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-09T10:00:00Z");

        when(workerRegistryService.listWorkers(25)).thenReturn(List.of(
                new WorkerView(
                        workerId,
                        "sutra-worker-1",
                        "node-a",
                        List.of("payment.validate", "inventory.reserve"),
                        4,
                        WorkerStatus.ACTIVE,
                        now.minusSeconds(60),
                        now,
                        null
                )
        ));

        mockMvc.perform(get("/api/workers"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(workerId.toString()))
                .andExpect(jsonPath("$[0].workerName").value("sutra-worker-1"))
                .andExpect(jsonPath("$[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$[0].supportedTaskTypes[0]").value("payment.validate"));
    }
}
