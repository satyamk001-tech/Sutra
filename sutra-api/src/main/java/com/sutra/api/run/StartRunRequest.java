package com.sutra.api.run;

import jakarta.validation.constraints.Size;
import tools.jackson.databind.JsonNode;

/**
 * Optional HTTP request body when initiating a workflow run.
 */
public record StartRunRequest(
        @Size(max = 32, message = "Trigger type must not exceed 32 characters")
        String triggerType,

        JsonNode inputPayload
) {
}
