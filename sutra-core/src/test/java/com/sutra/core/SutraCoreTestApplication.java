package com.sutra.core;

import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.ComponentScan;

/**
 * Test-only Spring Boot configuration anchor for integration tests inside {@code sutra-core}.
 */
@SpringBootConfiguration
@EnableAutoConfiguration
@ComponentScan("com.sutra.core")
public class SutraCoreTestApplication {
}
