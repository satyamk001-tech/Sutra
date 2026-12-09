package com.sutra.core.common;

import org.postgresql.util.PGobject;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.sql.SQLException;
import java.util.Objects;

/**
 * Serializes and deserializes PostgreSQL JSONB payloads via Spring Boot's Jackson 3 JsonMapper.
 */
@Component
public class JsonbCodec {

    private final JsonMapper jsonMapper;

    public JsonbCodec(JsonMapper jsonMapper) {
        this.jsonMapper = Objects.requireNonNull(jsonMapper, "jsonMapper must not be null");
    }

    /**
     * Converts a Java value to a PostgreSQL {@code jsonb} {@link PGobject}, normalizing {@code null} to {@code "{}" }.
     */
    public PGobject toPgJsonb(Object value) {
        try {
            PGobject pgObject = new PGobject();
            pgObject.setType("jsonb");
            pgObject.setValue(writeValueAsString(value));
            return pgObject;
        } catch (SQLException ex) {
            throw new IllegalStateException("Failed to create PGobject for jsonb", ex);
        }
    }

    /**
     * Parses a JSON string into a {@link JsonNode}, normalizing {@code null} or blank input to an empty object node.
     */
    public JsonNode readTree(String json) {
        if (json == null || json.isBlank()) {
            return jsonMapper.createObjectNode();
        }
        return jsonMapper.readTree(json);
    }

    /**
     * Deserializes a non-null JSON string into the requested target type.
     */
    public <T> T readValue(String json, Class<T> targetType) {
        if (json == null) {
            throw new IllegalArgumentException("json must not be null");
        }
        if (targetType == null) {
            throw new IllegalArgumentException("targetType must not be null");
        }
        return jsonMapper.readValue(json, targetType);
    }

    /**
     * Serializes a Java value to JSON text, normalizing {@code null} to {@code "{}" }.
     */
    public String writeValueAsString(Object value) {
        return value == null ? "{}" : jsonMapper.writeValueAsString(value);
    }
}
