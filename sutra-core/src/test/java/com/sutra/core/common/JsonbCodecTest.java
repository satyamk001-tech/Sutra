package com.sutra.core.common;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PGobject;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class JsonbCodecTest {

    private JsonMapper jsonMapper;
    private JsonbCodec codec;

    private record SamplePayload(String orderId, int amount) {
    }

    @BeforeEach
    void setUp() {
        jsonMapper = JsonMapper.builder().build();
        codec = new JsonbCodec(jsonMapper);
    }

    @Test
    void toPgJsonbSerializesMapAsJsonbPgObject() {
        PGobject pgObject = codec.toPgJsonb(Map.of("orderId", "ord-1", "amount", 42));

        assertThat(pgObject.getType()).isEqualTo("jsonb");
        assertThat(pgObject.getValue()).contains("\"orderId\":\"ord-1\"");
        assertThat(pgObject.getValue()).contains("\"amount\":42");
    }

    @Test
    void toPgJsonbNormalizesNullToEmptyJsonObject() {
        PGobject pgObject = codec.toPgJsonb(null);

        assertThat(pgObject.getType()).isEqualTo("jsonb");
        assertThat(pgObject.getValue()).isEqualTo("{}");
    }

    @Test
    void toPgJsonbSerializesJsonNode() {
        ObjectNode node = jsonMapper.createObjectNode();
        node.put("status", "READY");
        node.put("attempt", 1);

        PGobject pgObject = codec.toPgJsonb(node);

        assertThat(pgObject.getType()).isEqualTo("jsonb");
        assertThat(codec.readTree(pgObject.getValue())).isEqualTo(node);
    }

    @Test
    void readTreeNormalizesNullAndBlankToEmptyObjectNode() {
        JsonNode fromNull = codec.readTree(null);
        JsonNode fromBlank = codec.readTree("   \t\n ");

        assertThat(fromNull.isObject()).isTrue();
        assertThat(fromNull.isEmpty()).isTrue();
        assertThat(fromBlank.isObject()).isTrue();
        assertThat(fromBlank.isEmpty()).isTrue();
    }

    @Test
    void readTreeParsesValidJsonObject() {
        JsonNode parsed = codec.readTree("{\"k\":\"v\"}");

        assertThat(parsed.isObject()).isTrue();
        assertThat(parsed.get("k").asString()).isEqualTo("v");
    }

    @Test
    void readValueDeserializesRecordAndValidatesArguments() {
        SamplePayload payload = codec.readValue("{\"orderId\":\"ord-9\",\"amount\":7}", SamplePayload.class);

        assertThat(payload).isEqualTo(new SamplePayload("ord-9", 7));
        assertThatIllegalArgumentException().isThrownBy(() -> codec.readValue(null, SamplePayload.class));
        assertThatIllegalArgumentException().isThrownBy(() -> codec.readValue("{}", null));
    }

    @Test
    void writeValueAsStringNormalizesNullToEmptyJsonObject() {
        assertThat(codec.writeValueAsString(null)).isEqualTo("{}");
        assertThat(codec.writeValueAsString(new SamplePayload("ord-2", 15)))
            .isEqualTo("{\"orderId\":\"ord-2\",\"amount\":15}");
    }
}
