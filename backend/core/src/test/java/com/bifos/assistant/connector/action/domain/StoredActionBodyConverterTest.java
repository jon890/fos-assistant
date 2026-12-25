package com.bifos.assistant.connector.action.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class StoredActionBodyConverterTest {

    private final StoredActionBodyConverter converter = new StoredActionBodyConverter();


    @Test
    @DisplayName("빈칸과 칸 순서, 겹친 칸, 숫자 표기, 암호문, 깨진 글까지 한 글자도 바꾸지 않는다")
    void keepsEveryCharacter() {
        for (String stored : List.of("{ \"b\" : 1.50,\n\"a\":\"\\uc548\\ub155\" }", "{\"a\":1,\"a\":2}", "{\"amount\":1e3}", "v1.demo-iv.demo-sealed", "{", "")) {
            StoredActionBody read = converter.convertToEntityAttribute(stored);

            assertThat(read.text()).isEqualTo(stored);
            assertThat(converter.convertToDatabaseColumn(read)).isEqualTo(stored);
        }
    }


    @Test
    @DisplayName("지운 본문은 NULL 로 오간다")
    void keepsNull() {
        assertThat(converter.convertToEntityAttribute(null)).isNull();
        assertThat(converter.convertToDatabaseColumn(null)).isNull();
    }


    @Test
    @DisplayName("같은 글만 같은 값이고 글자로 내면 내용을 가린다")
    void comparesTextAndHidesIt() {
        StoredActionBody body = new StoredActionBody("{\"secret\":\"demo\"}");

        assertThat(body).isEqualTo(new StoredActionBody("{\"secret\":\"demo\"}")).isNotEqualTo(new StoredActionBody("{\"secret\": \"demo\"}"));
        assertThat(String.valueOf(body)).doesNotContain("secret").doesNotContain("demo");
    }
}
