package com.bifos.assistant.crypto.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ServerSecretMetaConverterTest {

    private final ServerSecretMetaConverter converter = new ServerSecretMetaConverter();


    @Test
    @DisplayName("저장된 부가 값을 읽어 다시 쓰면 모르는 칸까지 같은 글이다")
    void rewritesStoredText() {
        for (String stored : List.of(
            "{\"publicKey\":\"demo-key\",\"subject\":\"mailto:demo@example.com\"}",
            "{\"clientId\":\"demo\",\"appSlug\":\"demo-app\"}",
            "{\"clientId\":\"demo\",\"later\":\"모르는 칸\"}")) {
            assertThat(converter.convertToDatabaseColumn(converter.convertToEntityAttribute(stored))).isEqualTo(stored);
        }
    }


    @Test
    @DisplayName("빈 값은 NULL 로 쓰고 NULL 과 깨진 글은 빈 값으로 읽는다")
    void readsNullAndBrokenAsEmpty() {
        assertThat(converter.convertToDatabaseColumn(Map.of())).isNull();
        assertThat(converter.convertToDatabaseColumn(null)).isNull();
        assertThat(converter.convertToEntityAttribute(null)).isEmpty();
        for (String broken : List.of("", "{", "[]", "\"text\"")) {
            assertThat(converter.convertToEntityAttribute(broken)).as(broken).isEmpty();
        }
    }


    @Test
    @DisplayName("글자가 아닌 값은 없는 것으로 읽는다")
    void readsOnlyText() {
        assertThat(converter.convertToEntityAttribute("{\"clientId\":\"demo\",\"count\":3,\"none\":null,\"later\":{\"on\":true}}"))
            .isEqualTo(Map.of("clientId", "demo"));
    }


    @Test
    @DisplayName("칸 순서만 다른 부가 값은 같은 값이다")
    void ignoresOrder() {
        assertThat(converter.convertToEntityAttribute("{\"clientId\":\"demo\",\"appSlug\":\"app\"}"))
            .isEqualTo(converter.convertToEntityAttribute("{\"appSlug\":\"app\",\"clientId\":\"demo\"}"))
            .isEqualTo(Map.of("clientId", "demo", "appSlug", "app"));
    }
}
