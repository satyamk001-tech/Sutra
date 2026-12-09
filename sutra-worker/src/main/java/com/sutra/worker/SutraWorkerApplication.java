package com.sutra.worker;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Non-web worker runtime entry point for task polling, lease heartbeats, and handler execution.
 */
@SpringBootApplication(scanBasePackages = {"com.sutra.worker", "com.sutra.core"})
@ConfigurationPropertiesScan(basePackages = "com.sutra.worker")
public class SutraWorkerApplication {

    public static void main(String[] args) {
        SpringApplication.run(SutraWorkerApplication.class, args);
    }
}
