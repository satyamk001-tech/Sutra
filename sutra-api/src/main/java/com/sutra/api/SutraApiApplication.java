package com.sutra.api;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Control-plane Spring Boot entry point for workflow APIs, Flyway migrations, and recovery sweepers.
 */
@SpringBootApplication(scanBasePackages = {"com.sutra.api", "com.sutra.core"})
public class SutraApiApplication {

    public static void main(String[] args) {
        SpringApplication.run(SutraApiApplication.class, args);
    }
}
