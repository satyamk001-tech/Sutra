package com.sutra.core.common;

import org.hibernate.cfg.AvailableSettings;
import org.hibernate.type.format.jackson.Jackson3JsonFormatMapper;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import tools.jackson.databind.json.JsonMapper;

/**
 * Configures JPA entity scanning, repositories, and Hibernate Jackson 3 JSONB mapping.
 */
@Configuration(proxyBeanMethods = false)
@EntityScan(basePackages = "com.sutra.core")
@EnableJpaRepositories(basePackages = "com.sutra.core")
public class SutraPersistenceConfig {

    @Bean
    public HibernatePropertiesCustomizer jackson3JsonFormatMapperCustomizer(JsonMapper jsonMapper) {
        return properties -> properties.put(
            AvailableSettings.JSON_FORMAT_MAPPER,
            new Jackson3JsonFormatMapper(jsonMapper)
        );
    }
}
