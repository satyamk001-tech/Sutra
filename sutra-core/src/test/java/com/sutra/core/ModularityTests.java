package com.sutra.core;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

import static org.assertj.core.api.Assertions.assertThat;

class ModularityTests {

    @Test
    void verifiesCoreApplicationModuleBoundaries() {
        ApplicationModules modules = ApplicationModules.of(SutraCoreMarker.class);
        modules.verify();

        assertThat(modules.stream().map(module -> module.getIdentifier().toString()))
                .containsExactlyInAnyOrder(
                        "common",
                        "workflow",
                        "taskengine",
                        "workermanagement",
                        "eventsaudit",
                        "scheduler"
                );
    }
}
