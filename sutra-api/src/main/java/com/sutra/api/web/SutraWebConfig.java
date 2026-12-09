package com.sutra.api.web;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Configures OpenAPI documentation metadata and CORS access for the control-plane frontend.
 */
@Configuration
public class SutraWebConfig implements WebMvcConfigurer {

    @Bean
    public OpenAPI sutraOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("SUTRA Workflow Orchestration API")
                        .version("0.1.0")
                        .description("PostgreSQL-backed distributed DAG workflow registration, execution, and audit API"))
                .components(new Components()
                        .addSecuritySchemes("SutraApiKey", new SecurityScheme()
                                .type(SecurityScheme.Type.APIKEY)
                                .in(SecurityScheme.In.HEADER)
                                .name(ApiKeyAuthFilter.API_KEY_HEADER)))
                .addSecurityItem(new SecurityRequirement().addList("SutraApiKey"));
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/**")
                .allowedOrigins(
                        "http://localhost:5173",
                        "http://127.0.0.1:5173",
                        "http://localhost:3000",
                        "http://127.0.0.1:3000"
                )
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                .exposedHeaders("X-Sutra-Correlation-Id", "X-Sutra-Tenant-Id", "traceparent");
    }
}
